package com.deskone.data.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import com.deskone.core.model.BrowserLoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max

/**
 * 只接受固定网页动作，页面无法请求执行脚本。
 *
 * 坐标约定：截图像素与坐标点击使用同一坐标空间——截图是浏览器卡片可见区域的图像，
 * 点击时先把截图像素换算为渲染坐标（ViewportTransform.screenshotToRender），再直接派发给 WebView。
 * 局部截图（region）的坐标仍以整张可见卡片截图（采样后）的像素为参考系；返回的裁剪图像素
 * 通过 CapturePlan 加回裁剪原点后，再走同一套显示/渲染换算，因此裁剪后按返回图像素点击仍然正确。
 * 每次视口布局变化都会递增坐标版本，旧截图坐标失效并提示重新截图。
 */
internal class BrowserPilot(private val browser: BrowserController) {
    private val view get() = browser.requireWebView()
    private val tab = browser.state.value.activeTabId
    var enabled = true
        private set

    private var lastScreenshotVersion: Int? = null
    private var lastScreenshotWidth = 0
    private var lastScreenshotHeight = 0
    private var lastScreenshotPlan: CapturePlan? = null

    fun stop() {
        enabled = false
    }

    fun visible(): Boolean {
        if (!enabled) return false
        val web = browser.requireWebView()
        return browser.state.value.activeTabId == tab && web.isShown && web.hasWindowFocus()
    }

    private fun checkVisible() = check(visible()) { "浏览器已由用户接管或不在前台" }

    /** 返回直接写入 .out 的回复对象：`{"result": "..."}` 或 `{"image": base64, "meta": {...}}`。 */
    suspend fun execute(args: JSONObject): JSONObject {
        checkVisible()
        val action = args.getString("action")
        return when (action) {
            "viewport" -> applyViewport(args)
            "screenshot" -> capture(args)
            "click" -> if (args.has("x") || args.has("y")) clickAt(args) else pageAction(action, args)
            "open", "read", "fill", "scroll" -> pageAction(action, args)
            else -> error("不支持的动作")
        }
    }

    /** 应用视口设置（可选 width/height/zoom/fitMode/desktop），并返回从真实布局与网页读取的视口信息。 */
    private suspend fun applyViewport(args: JSONObject): JSONObject {
        val old = browser.viewport.value
        val rawFit = args.optString("fitMode").takeIf { it.isNotBlank() }
        val fitMode = if (rawFit == null) old.fitMode else {
            BrowserFitMode.fromWire(rawFit) ?: error("fitMode 仅支持 fit-width、fit-contain、actual-size")
        }
        val next = DesktopViewport(
            width = args.optInt("width", old.width),
            height = args.optInt("height", old.height),
            zoom = args.optInt("zoom", old.zoom),
            fitMode = fitMode,
            desktop = if (args.has("desktop")) args.optBoolean("desktop", old.desktop) else old.desktop,
        )
        val before = browser.coordinateVersion.value
        browser.setViewport(next)
        // 等 Compose 把新布局应用到 DesktopWebViewHost，且 WebView 真正量到新的渲染尺寸。
        withTimeoutOrNull(LAYOUT_TIMEOUT_MS) {
            while (true) {
                val layout = browser.layout.value
                if (layout != null && layout.settings == next &&
                    browser.appliedVersion() >= layout.version &&
                    view.width == layout.transform.renderWidth && view.height == layout.transform.renderHeight
                ) break
                delay(24)
            }
        }
        if (old.desktop != next.desktop) awaitLoad(UA_RELOAD_TIMEOUT_MS)
        delay(60)
        // 初始缩放变化后等待 Blink 按新视口重新布局（读真实 innerWidth 判断，不靠固定延时）。
        val expectedWidth = browser.layout.value?.takeIf { it.settings == next }?.expectedCssWidth
        if (expectedWidth != null && expectedWidth > 0) {
            withTimeoutOrNull(RELAYOUT_TIMEOUT_MS) {
                while (true) {
                    val metrics = readPageMetrics()
                    val actual = metrics?.optDouble("innerWidth", 0.0) ?: 0.0
                    if (actual > 0 && abs(actual - expectedWidth) <= max(2.0, expectedWidth * 0.02)) break
                    delay(60)
                }
            }
        }
        checkVisible()
        val info = viewportInfo()
        val changed = browser.coordinateVersion.value != before
        info.put("changed", changed)
        info.put("message", if (changed) "视口已变化，旧截图坐标已失效，请重新截图" else "视口未变化")
        return JSONObject().put("result", info.toString())
    }

    /**
     * 截取当前卡片可见区域；可选 region 按完整截图（采样后）像素裁剪局部。
     * 实际返回图片宽高、坐标版本、区域原点/完整截图尺寸（仅局部）与视口信息一并返回。
     */
    private suspend fun capture(args: JSONObject): JSONObject {
        awaitLoad()
        checkVisible()
        check(isWebUrl(view.url.orEmpty())) { "请先打开网页" }
        val layout = awaitStableLayout()
        val version = layout.version
        val info = viewportInfo(versionOverride = version)
        val transform = layout.transform
        // 区域在整张截图采样后的像素坐标系中校验；非法区域直接作为错误回给 Agent，不产生截图。
        val plan = try {
            BrowserCaptureGeometry.plan(transform.displayWidth, transform.displayHeight, BrowserCaptureGeometry.parseArgsRegion(args))
        } catch (e: IllegalArgumentException) {
            error(e.message ?: "截图区域无效")
        }
        val base64 = withContext(Dispatchers.Main.immediate) {
            val bitmap = Bitmap.createBitmap(plan.imageWidth, plan.imageHeight, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                // 截图坐标系：渲染坐标 → 显示像素 → 完整截图采样像素 → 减去裁剪原点得返回图像像素；
                // Canvas 调用顺序与 CaptureDrawTransform 的映射一致，整张截图时平移量为 0（与旧实现完全一致）。
                val draw = plan.drawTransform(transform)
                canvas.translate(draw.shiftX, draw.shiftY)
                canvas.scale(draw.sampleScaleX, draw.sampleScaleY)
                canvas.translate(draw.displayOffsetX, draw.displayOffsetY)
                canvas.scale(draw.renderScale, draw.renderScale)
                view.draw(canvas)
                withContext(Dispatchers.IO) {
                    val stream = java.io.ByteArrayOutputStream()
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "截图编码失败" }
                    android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP)
                }
            } finally {
                bitmap.recycle()
            }
        }
        lastScreenshotVersion = version
        lastScreenshotWidth = plan.imageWidth
        lastScreenshotHeight = plan.imageHeight
        lastScreenshotPlan = plan
        val meta = BrowserCaptureGeometry.meta(plan, version, info)
        return JSONObject().put("image", base64).put("meta", meta)
    }

    /** 按最近一次截图坐标点击；坐标版本不一致时拒绝并提示重新截图。 */
    private suspend fun clickAt(args: JSONObject): JSONObject {
        awaitLoad()
        checkVisible()
        check(isWebUrl(view.url.orEmpty())) { "请先打开网页" }
        val layout = awaitStableLayout()
        val shotVersion = lastScreenshotVersion ?: error("请先截图，再按截图坐标点击")
        val currentVersion = layout.version
        check(currentVersion > 0 && currentVersion == browser.coordinateVersion.value) { "视口正在变化，请重新截图后再点击" }
        check(shotVersion == currentVersion) {
            "视口已变化（坐标版本 $shotVersion → $currentVersion），旧截图坐标已失效，请重新截图"
        }
        check(args.has("x") && args.has("y")) { "坐标点击需要同时提供 x 和 y（截图像素）" }
        val x = args.optDouble("x", Double.NaN)
        val y = args.optDouble("y", Double.NaN)
        check(x.isFinite() && y.isFinite()) { "坐标必须是数字" }
        val plan = checkNotNull(lastScreenshotPlan) { "请先截图，再按截图坐标点击" }
        // 返回图像素（局部截图即裁剪图像素）→ 加回裁剪原点 → 完整截图显示/渲染换算；留白或越界仍拒绝点击。
        val point = plan.toRender(x.toFloat(), y.toFloat(), layout.transform)
            ?: error("坐标超出截图范围或位于留白区域，请重新截图")
        dispatchClick(point.x, point.y)
        return JSONObject().put(
            "result",
            "已点击截图坐标 (${x.toInt()}, ${y.toInt()})，坐标版本 $currentVersion；" +
                "渲染坐标 (${point.x.toInt()}, ${point.y.toInt()})",
        )
    }

    /** 物理点击：坐标已是 WebView 本地渲染像素，直接派发，不再经过宿主缩放。 */
    private fun dispatchClick(x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val events = listOf(
            MotionEvent.ACTION_DOWN to downTime,
            MotionEvent.ACTION_UP to SystemClock.uptimeMillis(),
        )
        for ((action, time) in events) {
            val event = MotionEvent.obtain(downTime, time, action, x, y, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    /** 打开/读取/选择器点击/填写/滚动等页面动作，保持原有脚本白名单。 */
    private suspend fun pageAction(action: String, args: JSONObject): JSONObject {
        if (action == "open") {
            val url = args.getString("url")
            check(isWebUrl(url)) { "仅可打开 HTTP 或 HTTPS 网页" }
            browser.navigate(url)
            delay(300)
        }
        awaitLoad()
        checkVisible()
        check(isWebUrl(view.url.orEmpty())) { "请先打开网页" }
        val query = JSONObject.quote(args.optString("selector"))
        val value = JSONObject.quote(args.optString("text"))
        val script = when (action) {
            "open", "read" -> """return JSON.stringify({title:document.title,text:document.body.innerText.slice(0,16000),
                controls:Array.from(document.querySelectorAll('a,button,input,textarea,select,[role=button]')).filter(e=>e.getClientRects().length).slice(0,80)
                .map(e=>[e.tagName,e.id,e.name,(e.innerText||e.placeholder||e.getAttribute('aria-label')||'').slice(0,100)])})"""
            "scroll" -> "window.scrollBy(0," + args.optInt("pixels", 0).coerceIn(-8000, 8000) + ");return 'ok'"
            "click", "fill" -> """const e=document.querySelector($query);
                if(!e||!e.getClientRects().length||e.disabled) throw Error('未找到可用控件');
                if(e.matches('input[type=password],input[type=file],[autocomplete=one-time-code]'))throw Error('请用户手动操作');
                e.scrollIntoView({block:'center'});
                if('$action'==='click') e.click();
                else {
                    if(!e.matches('input,textarea')||e.readOnly) throw Error('此处不可输入');
                    const proto=e.tagName==='INPUT'?HTMLInputElement.prototype:HTMLTextAreaElement.prototype;
                    Object.getOwnPropertyDescriptor(proto,'value').set.call(e,$value);
                    e.dispatchEvent(new Event('input',{bubbles:true}));
                    e.dispatchEvent(new Event('change',{bubbles:true}));
                } return 'ok'"""
            else -> error("不支持的动作")
        }
        val raw = evaluateJavascript("(()=>{try{$script}catch(e){return 'ERROR:'+e.message}})()") ?: "null"
        val result = JSONArray("[$raw]").optString(0)
        check(result != "null" && !result.startsWith("ERROR:")) { result.removePrefix("ERROR:") }
        return JSONObject().put("result", result)
    }

    /** 从真实 Android 布局与网页读取视口信息。 */
    private suspend fun viewportInfo(versionOverride: Int? = null): JSONObject {
        val settings = browser.viewport.value
        val layout = browser.layout.value
        val transform = layout?.transform
        val host = view.parent as? View
        val renderW = view.width
        val renderH = view.height
        val displayW = host?.width?.takeIf { it > 0 } ?: transform?.displayWidth ?: 0
        val displayH = host?.height?.takeIf { it > 0 } ?: transform?.displayHeight ?: 0
        val metrics = readPageMetrics()
        val cssW = metrics?.optDouble("innerWidth", 0.0)?.takeIf { it.isFinite() && it > 0 }?.toInt() ?: 0
        val cssH = metrics?.optDouble("innerHeight", 0.0)?.takeIf { it.isFinite() && it > 0 }?.toInt() ?: 0
        val appliedScale = if (transform != null && renderW == transform.renderWidth && renderH == transform.renderHeight) {
            transform.scale
        } else {
            0f
        }
        val layoutApplied = layout != null && transform != null &&
            browser.appliedVersion() >= layout.version &&
            renderW == transform.renderWidth && renderH == transform.renderHeight
        val version = versionOverride ?: browser.coordinateVersion.value
        val info = JSONObject()
            .put("requestedWidth", settings.width)
            .put("requestedHeight", settings.height)
            .put("renderWidth", renderW)
            .put("renderHeight", renderH)
            .put("cssViewportWidth", cssW)
            .put("cssViewportHeight", cssH)
            .put("displayWidth", displayW)
            .put("displayHeight", displayH)
            .put("fitScale", appliedScale)
            .put("zoom", settings.zoom)
            .put("desktop", settings.desktop)
            .put("fitMode", settings.fitMode.wire)
            .put("coordinateVersion", version)
            .put("coordinateSpace", "screenshot-pixels")
            .put("layoutApplied", layoutApplied)
        layout?.let {
            info.put("expectedCssWidth", round2(it.expectedCssWidth))
            info.put("expectedCssHeight", round2(it.expectedCssHeight))
            info.put("initialScalePercent", it.initialScalePercent)
            info.put("panX", it.panX)
            info.put("panY", it.panY)
        }
        if (metrics != null) {
            info.put("pageReadable", true)
            info.put("pageScale", metrics.optDouble("visualScale", 0.0))
            info.put("devicePixelRatio", metrics.optDouble("devicePixelRatio", 0.0))
            info.put("documentClientWidth", metrics.optInt("clientWidth", 0))
            info.put("documentClientHeight", metrics.optInt("clientHeight", 0))
            info.put("pageScrollX", metrics.optDouble("scrollX", 0.0))
            info.put("pageScrollY", metrics.optDouble("scrollY", 0.0))
        } else {
            info.put("pageReadable", false)
        }
        val shotVersion = lastScreenshotVersion
        if (shotVersion != null) {
            // 最近一次成功截图（可能是局部裁剪图）的像素尺寸：与点击 x/y 使用的坐标空间一致。
            info.put("screenshotWidth", lastScreenshotWidth)
            info.put("screenshotHeight", lastScreenshotHeight)
            info.put("screenshotCoordinateVersion", shotVersion)
            info.put("screenshotCurrent", shotVersion == version)
        }
        return info
    }

    /**
     * 等真实宿主尺寸、WebView 实测尺寸与已应用的视口布局一致（例如 PilotBar 从待授权切换为运行中会改变卡片高度）。
     * 只有三者一致时，截图/点击/上报的坐标才属于同一版本；超时则回退到当前布局，由调用方校验版本。
     */
    private suspend fun awaitStableLayout(timeoutMs: Long = 2000L): ViewportLayout {
        var stable: ViewportLayout? = null
        withTimeoutOrNull(timeoutMs) {
            while (true) {
                val host = view.parent as? View
                val layout = browser.layout.value
                if (layout != null && host != null && host.width > 0 && host.height > 0 &&
                    layout.transform.displayWidth == host.width && layout.transform.displayHeight == host.height &&
                    layout.transform.renderWidth == view.width && layout.transform.renderHeight == view.height &&
                    browser.appliedVersion() >= layout.version
                ) {
                    stable = layout
                    break
                }
                delay(16)
            }
        }
        return stable ?: checkNotNull(browser.layout.value) { "浏览器尚未完成布局" }
    }

    private fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    private suspend fun readPageMetrics(): JSONObject? {
        val script = """(()=>{try{const v=window.visualViewport;return JSON.stringify({innerWidth:window.innerWidth,innerHeight:window.innerHeight,clientWidth:document.documentElement?document.documentElement.clientWidth:0,clientHeight:document.documentElement?document.documentElement.clientHeight:0,devicePixelRatio:window.devicePixelRatio||0,visualScale:v&&v.scale?v.scale:0,scrollX:window.scrollX||0,scrollY:window.scrollY||0})}catch(e){return 'ERROR:'+e.message}})()"""
        val raw = evaluateJavascript(script) ?: return null
        val text = runCatching { JSONArray("[$raw]").optString(0) }.getOrNull() ?: return null
        if (!text.startsWith("{")) return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private suspend fun evaluateJavascript(script: String): String? = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine<String?> { continuation ->
            try {
                view.evaluateJavascript(script) { value -> if (continuation.isActive) continuation.resume(value) }
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private suspend fun awaitLoad(timeoutMs: Long = LOAD_TIMEOUT_MS) {
        if (browser.state.value.loadState != BrowserLoadState.LOADING) return
        withTimeoutOrNull(timeoutMs) {
            while (browser.state.value.loadState == BrowserLoadState.LOADING) delay(80)
        }
    }

    companion object {
        private const val LOAD_TIMEOUT_MS = 20_000L
        private const val LAYOUT_TIMEOUT_MS = 5_000L
        private const val UA_RELOAD_TIMEOUT_MS = 10_000L
        private const val RELAYOUT_TIMEOUT_MS = 1_500L

        val labels = mapOf(
            "viewport" to "调整分辨率与缩放",
            "open" to "打开页面",
            "read" to "读取页面",
            "click" to "点击控件",
            "fill" to "填写内容",
            "scroll" to "滚动页面",
            "screenshot" to "截取当前视图",
        )

        fun isWebUrl(raw: String): Boolean = runCatching {
            val uri = URI(raw)
            uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
        }.getOrDefault(false)
    }
}
