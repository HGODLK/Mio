@file:Suppress("DEPRECATION")

package com.deskone.ui.office

import android.app.LocalActivityManager
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.deskone.MainActivity
import com.deskone.data.workspace.OfficeFileTypes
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

    fun attach(frame: FrameLayout, file: File) {
        val content = view ?: run {
            val uri = FileProvider.getUriForFile(parent, "${parent.packageName}.fileprovider", file)
            val intent = Intent(parent, LOActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setDataAndType(uri, OfficeFileTypes.mimeTypeOf(file.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            manager.dispatchCreate(null)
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
        manager.dispatchDestroy(true)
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
        AndroidView(modifier = modifier, factory = { context ->
            FrameLayout(context).apply {
                runCatching { host.attach(this, file) }.onFailure {
                    addView(android.widget.TextView(context).apply {
                        text = "Collabora 未能加载，请切换到快速预览或选择“用…打开”"
                        gravity = android.view.Gravity.CENTER
                    }, -1, -1)
                }
            }
        })
    }
}
