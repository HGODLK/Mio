package com.deskone.data.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import kotlin.coroutines.resume

/** 只接受固定网页动作，页面无法请求执行脚本。 */
internal class BrowserPilot(private val browser: BrowserController) {
    private val view get() = browser.requireWebView()
    private val tab = browser.state.value.activeTabId
    var enabled = true
        private set

    fun stop() { enabled = false }
    fun visible() = enabled && browser.state.value.activeTabId == tab && view.isShown && view.hasWindowFocus()
    private fun checkVisible() = check(visible()) { "浏览器已由用户接管或不在前台" }

    suspend fun execute(args: JSONObject): String {
        checkVisible()
        val action = args.getString("action")
        if (action == "viewport") {
            val old = browser.viewport.value
            val next = DesktopViewport(args.optInt("width",old.width), args.optInt("height",old.height), args.optInt("zoom",old.zoom))
            browser.setViewport(next)
            withTimeout(3000) { while (view.width != next.width || view.height != next.height) delay(32) }
            delay(120)
            checkVisible()
            return "桌面视口 " + next.width + "×" + next.height + " · " + next.zoom + "%"
        }
        if (action == "open") {
            val url = args.getString("url")
            require(isWebUrl(url)) { "仅可打开 HTTP 或 HTTPS 网页" }
            browser.navigate(url)
            delay(300)
        }
        while (browser.state.value.loadState == com.deskone.core.model.BrowserLoadState.LOADING) delay(100)
        checkVisible()
        check(isWebUrl(view.url.orEmpty())) { "请先打开网页" }
        if (action == "screenshot") return capture(view)
        if (action == "click" && (args.has("x") || args.has("y"))) {
            val x = args.getInt("x")
            val y = args.getInt("y")
            require(x in 0 until view.width && y in 0 until view.height) { "坐标超出截图范围，请重新截图" }
            val now = android.os.SystemClock.uptimeMillis()
            for (type in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(now, android.os.SystemClock.uptimeMillis(), type, x.toFloat(), y.toFloat(), 0)
                try { view.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            return "已点击 ($x, $y)"
        }
        val query = JSONObject.quote(args.optString("selector"))
        val value = JSONObject.quote(args.optString("text"))
        val script = when (action) {
            "open", "read" -> """return JSON.stringify({title:document.title,text:document.body.innerText.slice(0,16000),
                controls:Array.from(document.querySelectorAll('a,button,input,textarea,select,[role=button]')).filter(e=>e.getClientRects().length).slice(0,80)
                .map(e=>[e.tagName,e.id,e.name,(e.innerText||e.placeholder||e.getAttribute('aria-label')||'').slice(0,100)])})"""
            "scroll" -> "window.scrollBy(0," + args.getInt("pixels").coerceIn(-8000,8000) + ");return 'ok'"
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
        val raw = suspendCancellableCoroutine<String> { cont ->
            view.evaluateJavascript("(()=>{try{$script}catch(e){return 'ERROR:'+e.message}})()") {
                if (cont.isActive) cont.resume(it ?: "null")
            }
        }
        val result = JSONArray("[$raw]").optString(0)
        check(result != "null" && !result.startsWith("ERROR:")) { result.removePrefix("ERROR:") }
        return result
    }

    private suspend fun capture(web: WebView): String {
        val bitmap = androidx.core.graphics.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888)
        try {
            web.draw(Canvas(bitmap))
            return withContext(Dispatchers.IO) {
                val stream = java.io.ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP)
            }
        } finally { bitmap.recycle() }
    }
    companion object {
        val labels = mapOf("viewport" to "调整分辨率与缩放", "open" to "打开页面", "read" to "读取页面", "click" to "点击控件",
            "fill" to "填写内容", "scroll" to "滚动页面", "screenshot" to "截取当前视图")
        fun isWebUrl(raw: String) = runCatching {
            val uri = URI(raw)
            uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
        }.getOrDefault(false)
    }
}
