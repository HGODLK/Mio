@file:Suppress("DEPRECATION")

package com.mio.ui.office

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
    var ready by mutableStateOf(false)

    fun checkPage() {
        val page = (view as? ViewGroup)?.descendants?.filterIsInstance<android.webkit.WebView>()?.firstOrNull() ?: return
        if (!page.isAttachedToWindow || page.width == 0 || page.height == 0) return
        // 页面框架先于文档创建，单看 canvas 存在会误判空白页。
        val probe = """
            (() => {
                const canvas = document.getElementById('document-canvas');
                return Boolean(typeof app !== 'undefined' && app.map && app.map._docLoaded &&
                    canvas && canvas.clientWidth && canvas.clientHeight);
            })()
        """.trimIndent()
        runCatching {
            page.evaluateJavascript(probe) {
                if (it == "true" && page.isAttachedToWindow) ready = true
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
        LaunchedEffect(host) {
            var checks = 0
            while (!host.ready && !host.failed) {
                kotlinx.coroutines.delay(if (timedOut) 2000L else 500L)
                host.checkPage()
                if (++checks == 40) timedOut = true
            }
        }
        Box(modifier) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                FrameLayout(context).apply {
                    runCatching { host.attach(this, file) }.onFailure { host.failed = true }
                }
            })
            if (!host.ready) {
                Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = com.mio.theme.LocalDeskPalette.current.container) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(when {
                            host.failed -> "文档打开失败"
                            timedOut -> "文档仍未就绪"
                            else -> "正在加载文档…"
                        }, color = com.mio.theme.LocalDeskPalette.current.textPrimary)
                        TextButton(onClick = host::fallback) { Text("快速预览") }
                    }
                }
            }
        }
    }
}
