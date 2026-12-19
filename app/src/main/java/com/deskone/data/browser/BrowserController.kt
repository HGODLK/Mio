package com.deskone.data.browser

import android.annotation.SuppressLint
import android.app.Activity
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/** 唯一 System WebView 的宿主控制。多标签共享这一个渲染实例。 */
@SuppressLint("SetJavaScriptEnabled")
class BrowserController(private val cdpProxy: CdpLoopbackProxy) {
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()
    val cdpState: StateFlow<CdpProxyState> = cdpProxy.state

    private val _viewport = MutableStateFlow(DesktopViewport())
    val viewport = _viewport.asStateFlow()

    fun setViewport(next: DesktopViewport) {
        val previous = _viewport.value
        _viewport.value = next
        val view = webView ?: return
        view.context.getSharedPreferences("browser_view", 0).edit()
            .putInt("desktopWidth", next.width).putInt("desktopHeight", next.height).putInt("zoom", next.zoom).apply()
        view.setInitialScale(next.zoom)
        if (previous.zoom != next.zoom) view.zoomBy(next.zoom.toFloat() / previous.zoom)
    }

    private var webView: WebView? = null
    private var clearHistoryOnFinish = false

    val isWebViewReady: Boolean get() = webView != null

    fun attach(activity: Activity) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { attach(activity) }
            return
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
        }
    }

    fun requireWebView(): WebView = checkNotNull(webView) { "WebView 尚未附加到 Activity" }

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
        val prefs = activity.getSharedPreferences("browser_view", 0)
        _viewport.value = DesktopViewport(prefs.getInt("desktopWidth", 1920), prefs.getInt("desktopHeight", 1080), prefs.getInt("zoom", 100))
        val view = WebView(activity)
        view.setInitialScale(_viewport.value.zoom)
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.setBackgroundColor(Color.parseColor("#121314"))
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(true)
            useWideViewPort = true
            loadWithOverviewMode = false
            val chrome = Regex("Chrome/[0-9.]+").find(userAgentString)?.value ?: "Chrome/130.0.0.0"
            userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
        }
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
    }
}