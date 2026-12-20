@file:Suppress("DEPRECATION")

package com.mio.ui.office

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import android.app.LocalActivityManager
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.lifecycle.LifecycleEventObserver
import com.mio.MainActivity
import com.mio.data.workspace.OfficeFileTypes
import org.libreoffice.androidlib.LOActivity
import java.io.File

/** Collabora 的 JNI 依赖原有 Activity。只挂载子窗口视图，不在系统任务栈中启动新窗口。 */
internal class OfficeHost(private val parent: MainActivity, private val close: () -> Unit) {
    private val manager = LocalActivityManager(parent, true)
    private val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME -> manager.dispatchResume()
            Lifecycle.Event.ON_PAUSE -> manager.dispatchPause(false)
            Lifecycle.Event.ON_STOP -> manager.dispatchStop()
            else -> Unit
        }
    }
    private val childClose: (android.app.Activity) -> Boolean = { child ->
        (child === manager.currentActivity).also { if (it) close() }
    }
    private var view: View? = null
    private var opened: android.net.Uri? = null
    private var created = false
    var failed by mutableStateOf(false)
    var info by mutableStateOf<CanvasInfo?>(null)
    val ready get() = info != null
    private val page get() = (view as? ViewGroup)?.descendants?.filterIsInstance<android.webkit.WebView>()?.firstOrNull()

    fun action(script: String) {
        page?.evaluateJavascript(script) { checkPage() }
    }

    fun select(type: String, point: androidx.compose.ui.geometry.Offset, count: Int) {
        val web = page ?: return
        if (web.width <= 0 || web.height <= 0) return
        val x = (point.x / web.width).coerceIn(0f, 1f)
        val y = (point.y / web.height).coerceIn(0f, 1f)
        web.evaluateJavascript("window.mioControls.select('$type',$x,$y,$count)", null)
    }

    private var copying: kotlinx.coroutines.Job? = null
    fun copySelection() {
        val web = page ?: return
        if (copying?.isActive == true) return
        web.evaluateJavascript("window.mioControls.copy()", null)
        copying = parent.lifecycleScope.launch {
            var copied = false
            repeat(24) {
                kotlinx.coroutines.delay(85)
                if (copied || !web.isAttachedToWindow) return@launch
                web.evaluateJavascript("window.mioControls.take()") { raw ->
                    if (!web.isAttachedToWindow || raw == null || raw == "null") return@evaluateJavascript
                    val text = runCatching { org.json.JSONArray("[$raw]").getString(0) }.getOrNull().orEmpty()
                    if (text.isNotEmpty()) {
                        copied = true
                        parent.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Mio", text))
                    }
                }
            }
            if (!copied) android.widget.Toast.makeText(parent, "未取得选中内容", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun zoom(increase: Boolean) = action(if (increase) "app.dispatcher.dispatch('zoomin')" else "app.dispatcher.dispatch('zoomout')")
    fun part(index: Int) = action("app.map.setPart($index)")
    fun pan(x: Float, y: Float) {
        page?.evaluateJavascript("app.map.fire('scrollby',{x:$x,y:$y})", null)
    }

    fun checkPage() {
        val web = page ?: return
        if (!web.isAttachedToWindow || web.width == 0 || web.height == 0) return
        web.isLongClickable = false
        web.isFocusable = false
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        web.setOnTouchListener { _, _ -> true }
        runCatching {
            web.evaluateJavascript(CanvasProbe) { result ->
                if (!web.isAttachedToWindow) return@evaluateJavascript
                if (result == "false") {
                    info = null
                    failed = true
                    fallback()
                } else canvasInfo(result)?.let { info = it }
            }
        }.onFailure { failed = true }
    }

    fun fallback() = close()

    fun attach(frame: FrameLayout, file: File) {
        val content = view ?: run {
            val uri = OfficeReadProvider.register(parent.packageName, file).also { opened = it }
            val intent = Intent(parent, LOActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setDataAndType(uri, OfficeFileTypes.mimeTypeOf(file.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            manager.dispatchCreate(null)
            created = true
            parent.closeOfficeChild = childClose
            val window = checkNotNull(manager.startActivity("deskone-office", intent))
            parent.lifecycle.addObserver(observer)
            window.decorView.also { view = it }
        }
        (content.parent as? ViewGroup)?.removeView(content)
        frame.addView(content, -1, -1)
    }

    fun release() {
        copying?.cancel()
        if (parent.closeOfficeChild === childClose) parent.closeOfficeChild = null
        parent.lifecycle.removeObserver(observer)
        opened?.let(OfficeReadProvider::release)
        opened = null
        if (created) manager.dispatchDestroy(true)
        created = false
        view = null
    }
}

@Composable
internal fun rememberOfficeHost(file: File?, close: () -> Unit): Pair<OfficeHost, File>? {
    val parent = LocalActivity.current as? MainActivity ?: return null
    if (file == null) return null
    val latest by rememberUpdatedState(close)
    val host = remember(parent, file, file.lastModified(), file.length()) { OfficeHost(parent) { latest() } }
    DisposableEffect(host) { onDispose { host.release() } }
    return host to file
}

@Composable
internal fun OfficeSurface(binding: Pair<OfficeHost, File>, modifier: Modifier) {
    val (host, file) = binding
    key(host) {
        var timedOut by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(false) }
        LaunchedEffect(host) {
            var checks = 0
            while (!host.failed) {
                kotlinx.coroutines.delay(if (host.ready) 400L else if (timedOut) 1800L else 250L)
                host.checkPage()
                if (!host.ready) {
                    loading = true
                    if (++checks == 80) timedOut = true
                }
            }
        }
        val images by produceState(emptyList<String>(), file) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { embeddedImages(file) }
        }
        var gallery by remember { mutableStateOf(false) }
        Column(modifier) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val alpha by androidx.compose.animation.core.animateFloatAsState(
                    if (host.ready) 1f else 0f, com.mio.motion.deskTween(210), label = "文档就绪")
                AndroidView(modifier = Modifier.fillMaxSize().graphicsLayer {
                    this.alpha = alpha
                    translationY = (1f - alpha) * 12.dp.toPx()
                }, factory = { context ->
                    FrameLayout(context).apply {
                        runCatching { host.attach(this, file) }.onFailure { host.failed = true }
                    }
                })
                if (host.info?.playing == true) {
                    Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) {
                        host.action("app.map.slideShowPresenter._slideShowNavigator.dispatchEffect()")
                    })
                } else if (host.ready) ReaderInput(host, Modifier.fillMaxSize())
                if (gallery) OfficeImages(file, images) { gallery = false }
                if (!host.ready && (host.failed || timedOut)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (host.failed) "无法打开文档" else "文档仍未就绪",
                            color = com.mio.theme.LocalDeskPalette.current.textSecondary)
                        TextButton(onClick = host::fallback) { Text("快速预览") }
                    }
                } else if (loading && !host.ready) {
                    val pulse = remember { androidx.compose.animation.core.Animatable(.35f) }
                    LaunchedEffect(Unit) {
                        if (com.mio.motion.DeskMotionDurationScale.reduceMotion) pulse.snapTo(1f)
                        else while (true) {
                            pulse.animateTo(1f, com.mio.motion.deskTween(520))
                            pulse.animateTo(.35f, com.mio.motion.deskTween(520))
                        }
                    }
                    Box(Modifier.size(9.dp).graphicsLayer { this.alpha = pulse.value }
                        .background(com.mio.theme.LocalDeskPalette.current.accent, androidx.compose.foundation.shape.CircleShape))
                }
            }
            if (!gallery) host.info?.let { ReaderBar(host, it, images) { gallery = true } }
        }
    }
}
