package com.deskone.data.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.deskone.cdp.CdpLoopbackProxy
import com.deskone.core.model.BrowserLoadState
import com.deskone.core.model.BrowserTab
import com.deskone.core.model.BrowserUiState
import com.deskone.core.model.CdpProxyState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.roundToInt

/** 浏览器卡片可见区域的真实像素尺寸与密度，由 Compose 布局回调上报。 */
data class DisplayArea(val width: Int, val height: Int, val density: Float)

/** 唯一 System WebView 的宿主控制。多标签共享这一个渲染实例，窗口拖动/视口调整只重排不重建。 */
@SuppressLint("SetJavaScriptEnabled")
class BrowserController(private val cdpProxy: CdpLoopbackProxy) {
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()
    val cdpState: StateFlow<CdpProxyState> = cdpProxy.state

    private val _viewport = MutableStateFlow(DesktopViewport.DEFAULT)
    val viewport: StateFlow<DesktopViewport> = _viewport.asStateFlow()

    private val _display = MutableStateFlow<DisplayArea?>(null)
    val display: StateFlow<DisplayArea?> = _display.asStateFlow()

    /** 当前纯逻辑布局（渲染尺寸、原生缩放、偏移、初始缩放、坐标版本）。 */
    private val _layout = MutableStateFlow<ViewportLayout?>(null)
    val layout: StateFlow<ViewportLayout?> = _layout.asStateFlow()

    private val _coordinateVersion = MutableStateFlow(0)
    val coordinateVersion: StateFlow<Int> = _coordinateVersion.asStateFlow()

    private val versionTracker = CoordinateVersionTracker()
    private var panX = 0f
    private var panY = 0f

    @Volatile
    private var appliedVersion = -1

    private var prefs: SharedPreferences? = null
    private var prefsLoaded = false
    private var desktopUa: String = ""
    private var mobileUa: String = ""
    private var webView: WebView? = null
    private var clearHistoryOnFinish = false

    val isWebViewReady: Boolean get() = webView != null

    fun attach(activity: Activity) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { attach(activity) }
            return
        }
        val shared = activity.getSharedPreferences(PREFS_NAME, 0)
        prefs = shared
        if (!prefsLoaded) {
            _viewport.value = DesktopViewport.restore(
                width = shared.getInt(KEY_WIDTH, DesktopViewport.DEFAULT.width),
                height = shared.getInt(KEY_HEIGHT, DesktopViewport.DEFAULT.height),
                zoom = shared.getInt(KEY_ZOOM, DesktopViewport.DEFAULT.zoom),
                fitMode = shared.getString(KEY_FIT_MODE, null),
                desktop = shared.getBoolean(KEY_DESKTOP, true),
            )
            prefsLoaded = true
        }
        if (webView == null) createWebView(activity)
        if (_state.value.tabs.isEmpty()) {
            val id = UUID.randomUUID().toString()
            val tab = BrowserTab(id = id, title = "新标签页", url = HOME_URL)
            _state.value = BrowserUiState(tabs = listOf(tab), activeTabId = id, loadState = BrowserLoadState.IDLE)
            loadActiveTab(clearHistory = true)
        }
    }

    fun detach(destroy: Boolean) {
        if (!destroy) return
        main.post {
            runCatching { webView?.stopLoading() }
            runCatching { webView?.loadUrl("about:blank") }
            runCatching { webView?.destroy() }
            webView = null
            appliedVersion = -1
        }
    }

    fun requireWebView(): WebView = checkNotNull(webView) { "WebView 尚未附加到 Activity" }

    /** Compose 上报浏览器卡片可见区域尺寸；拖动分隔线只会走这里重算布局，不触发网页重载。 */
    fun setDisplayArea(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0 || density <= 0f) return
        val next = DisplayArea(width, height, density)
        if (_display.value == next) return
        _display.value = next
        recomputeLayout()
    }

    /**
     * 更新视口设置（用户界面或 Agent）。分辨率/缩放/显示方式变化只重排 WebView，
     * 不清 Cookie、不重建 WebView；只有切换桌面/移动 UA 时才刷新当前网页。
     */
    fun setViewport(next: DesktopViewport) {
        val previous = _viewport.value
        if (previous == next) return
        if (previous.fitMode != next.fitMode || previous.width != next.width ||
            previous.height != next.height || previous.desktop != next.desktop
        ) {
            panX = 0f
            panY = 0f
        }
        _viewport.value = next
        persist(next)
        if (previous.desktop != next.desktop) switchUserAgent(next.desktop)
        recomputeLayout()
    }

    /** ACTUAL_SIZE 下平移可见窗口（内容相对卡片的滚动偏移），自动夹取到有效范围。 */
    fun panBy(dx: Float, dy: Float) {
        if (_viewport.value.fitMode != BrowserFitMode.ACTUAL_SIZE) return
        panX += dx
        panY += dy
        recomputeLayout()
    }

    /** 由滚动条拖动直接设置绝对平移量。 */
    fun setPan(x: Float, y: Float) {
        if (_viewport.value.fitMode != BrowserFitMode.ACTUAL_SIZE) return
        panX = x
        panY = y
        recomputeLayout()
    }

    /** 由 DesktopWebViewHost 在真正把布局应用到 WebView 后回调。 */
    fun onHostApplied(layout: ViewportLayout) {
        appliedVersion = layout.version
    }

    fun appliedVersion(): Int = appliedVersion

    private fun recomputeLayout() {
        val area = _display.value ?: return
        val plan = BrowserViewportLayoutPlanner.plan(
            settings = _viewport.value,
            displayWidth = area.width,
            displayHeight = area.height,
            density = area.density,
            panX = panX,
            panY = panY,
        ) ?: return
        panX = plan.panX
        panY = plan.panY
        val version = versionTracker.update(plan)
        val next = plan.copy(version = version)
        _coordinateVersion.value = version
        if (_layout.value != next) _layout.value = next
    }

    private fun persist(next: DesktopViewport) {
        prefs?.edit()?.apply {
            putInt(KEY_WIDTH, next.width)
            putInt(KEY_HEIGHT, next.height)
            putInt(KEY_ZOOM, next.zoom)
            putString(KEY_FIT_MODE, next.fitMode.wire)
            putBoolean(KEY_DESKTOP, next.desktop)
        }?.apply()
    }

    private fun switchUserAgent(desktop: Boolean) {
        val view = webView ?: return
        val target = if (desktop) desktopUa else mobileUa
        if (target.isBlank() || view.settings.userAgentString == target) return
        view.settings.userAgentString = target
        val url = view.url.orEmpty()
        // UA 变化需要重新请求页面才能让服务端返回对应布局；分辨率/缩放/显示方式调整不会走这里。
        if (url.startsWith("http://") || url.startsWith("https://")) {
            _state.update { it.copy(loadState = BrowserLoadState.LOADING, errorMessage = null) }
            view.reload()
        }
    }

    fun newTab(url: String = HOME_URL) {
        val id = UUID.randomUUID().toString()
        val tab = BrowserTab(id = id, title = if (url == HOME_URL) "新标签页" else url, url = url)
        _state.update { it.copy(tabs = it.tabs + tab, activeTabId = id, loadState = BrowserLoadState.LOADING, errorMessage = null) }
        loadActiveTab(clearHistory = true)
    }

    fun selectTab(id: String) {
        if (_state.value.activeTabId == id) return
        if (_state.value.tabs.none { it.id == id }) return
        _state.update { it.copy(activeTabId = id, loadState = BrowserLoadState.LOADING, errorMessage = null) }
        loadActiveTab(clearHistory = true)
    }

    fun closeTab(id: String) {
        val current = _state.value
        if (current.tabs.none { it.id == id }) return
        val remaining = current.tabs.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            newTab()
            return
        }
        val nextId = if (current.activeTabId == id) remaining.last().id else current.activeTabId
        _state.update { it.copy(tabs = remaining, activeTabId = nextId) }
        if (current.activeTabId == id) loadActiveTab(clearHistory = true)
    }

    fun navigate(rawInput: String) {
        val url = normalizeUrl(rawInput)
        val current = _state.value
        val activeId = current.activeTabId
        _state.update { state ->
            state.copy(
                tabs = state.tabs.map { if (it.id == activeId) it.copy(url = url, title = titleFor(url)) else it },
                loadState = BrowserLoadState.LOADING,
                errorMessage = null,
            )
        }
        load(url, clearHistory = false)
    }

    fun back() {
        val view = webView ?: return
        if (view.canGoBack()) view.goBack()
    }

    fun forward() {
        val view = webView ?: return
        if (view.canGoForward()) view.goForward()
    }

    fun reload() {
        val view = webView ?: return
        _state.update { it.copy(loadState = BrowserLoadState.LOADING, errorMessage = null) }
        view.reload()
    }

    fun loadActiveTab(clearHistory: Boolean) {
        val url = _state.value.activeTab?.url ?: HOME_URL
        load(url, clearHistory)
    }

    private fun load(url: String, clearHistory: Boolean) {
        val view = webView ?: return
        clearHistoryOnFinish = clearHistory
        _state.update { it.copy(loadState = BrowserLoadState.LOADING, progress = 0.05f, errorMessage = null) }
        view.loadUrl(url)
    }

    private fun createWebView(activity: Activity) {
        WebView.setWebContentsDebuggingEnabled(true)
        val view = WebView(activity)
        val systemUa = view.settings.userAgentString.orEmpty()
        mobileUa = systemUa
        desktopUa = buildDesktopUserAgent(systemUa)
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.setBackgroundColor(Color.parseColor("#121314"))
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // 页面缩放只由 ViewportLayoutPlanner 通过初始缩放控制；禁用 WebView 自己的缩放/双击，
            // 避免 pinch/双击改变页面比例后与截图像素坐标不一致。
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            // 固定桌面布局宽度：关闭宽视口回退，让 Blink 按 icb/初始缩放计算布局宽度（= 桌面宽度 / 页面缩放）。
            useWideViewPort = false
            loadWithOverviewMode = false
            // 页面文字缩放固定 100%，不跟随系统字体缩放。
            textZoom = 100
            userAgentString = if (_viewport.value.desktop) desktopUa else mobileUa
        }
        view.setInitialScale(100)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "file" || uri.scheme == "about") return false
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                updateActiveTab(url = url, title = null)
                _state.update { it.copy(loadState = BrowserLoadState.LOADING, errorMessage = null) }
                updateHistory()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (clearHistoryOnFinish) {
                    view.clearHistory()
                    clearHistoryOnFinish = false
                }
                updateActiveTab(url = url, title = view.title)
                _state.update { it.copy(loadState = BrowserLoadState.READY, progress = 1f, errorMessage = null) }
                updateHistory()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                updateActiveTab(url = url, title = null)
                updateHistory()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                _state.update {
                    it.copy(loadState = BrowserLoadState.ERROR, errorMessage = "页面加载失败（${error.errorCode}）：${error.description}")
                }
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                _state.update { it.copy(progress = newProgress / 100f) }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) updateActiveTab(url = null, title = title)
            }
        }
        webView = view
    }

    private fun updateActiveTab(url: String?, title: String?) {
        val id = _state.value.activeTabId
        _state.update { state ->
            state.copy(tabs = state.tabs.map { tab ->
                if (tab.id != id) tab else tab.copy(
                    url = url?.takeIf { it.isNotBlank() } ?: tab.url,
                    title = title?.takeIf { it.isNotBlank() && it != "about:blank" } ?: tab.title,
                )
            })
        }
    }

    private fun updateHistory() {
        val view = webView ?: return
        _state.update { it.copy(canGoBack = view.canGoBack(), canGoForward = view.canGoForward()) }
    }

    fun normalizeUrl(raw: String): String {
        val input = raw.trim()
        if (input.isEmpty()) return HOME_URL
        if (input.startsWith("http://") || input.startsWith("https://") || input.startsWith("file://") || input.startsWith("about:")) return input
        if (input.startsWith("localhost:") || input.startsWith("127.0.0.1:") || input.startsWith("0.0.0.0:")) return "http://$input"
        if (input.contains('.') && !input.contains(' ')) return "https://$input"
        return "https://www.bing.com/search?q=" + Uri.encode(input)
    }

    private fun titleFor(url: String): String = when {
        url == HOME_URL -> "新标签页"
        url == "about:blank" -> "新标签页"
        else -> Uri.parse(url).host ?: url.take(48)
    }

    companion object {
        const val HOME_URL = "about:blank"
        private const val PREFS_NAME = "browser_view"
        private const val KEY_WIDTH = "desktopWidth"
        private const val KEY_HEIGHT = "desktopHeight"
        private const val KEY_ZOOM = "zoom"
        private const val KEY_FIT_MODE = "fitMode"
        private const val KEY_DESKTOP = "desktop"

        /** 由系统 WebView UA 的 Chrome 版本拼出桌面 Chrome UA；不改变 Cookie/登录会话。 */
        fun buildDesktopUserAgent(systemUa: String): String {
            val chrome = Regex("Chrome/[0-9.]+").find(systemUa)?.value ?: "Chrome/130.0.0.0"
            return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
        }

        /** 供单测/纯逻辑使用：把密度无关的百分比换算成整数初始缩放。 */
        internal fun roundedInitialScale(rawPercent: Double, density: Float): Int {
            val maxPercent = (500.0 * density).roundToInt().coerceAtLeast(1)
            return rawPercent.roundToInt().coerceIn(1, maxPercent)
        }
    }
}