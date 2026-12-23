package com.mio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import com.mio.notification.retryMessageId
import com.mio.motion.DeskMotionDurationScale
import com.mio.motion.deskFrameClock
import com.mio.notification.BackgroundTaskNotifier
import com.mio.notification.DeskNotifications
import com.mio.notification.NotificationPermission
import com.mio.ui.DeskOneApp
import com.mio.ui.command.handleShortcut
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container: AppContainer
        get() = (application as DeskOneApplication).container

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var pendingNotificationThreadId: String? = null
    private var pendingNotificationRetry: String? = null
    private var pendingTaskRun: String? = null
    private var resumed = false

    internal var closeOfficeChild: ((android.app.Activity) -> Boolean)? = null

    @Deprecated("用于面板内的本地子窗口")
    override fun finishFromChild(child: android.app.Activity) {
        if (closeOfficeChild?.invoke(child) != true && child !is org.libreoffice.androidlib.LOActivity) {
            super.finishFromChild(child)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container.onOpened()
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        container.browserController.attach(this)
        // 后台完成/待授权提醒：只订阅现有 graph 流，不改 AppContainer / AppGraph / AgentChatController。
        BackgroundTaskNotifier.start(applicationContext, container.scope, container.bootstrap) { container.graph }
        readNotificationIntent(intent)
        lifecycleScope.launch {
            container.bootstrap.filter { it.ready }.first()
            container.graph?.initialization?.revealed?.first { it }
            if (isFinishing || isDestroyed) return@launch
            requestNotificationPermissionWhenReady()
            consumeNotificationIntent()
            if (resumed) container.graph?.agent?.usb?.onForeground(true)
        }
        val composition = window.decorView.createLifecycleAwareWindowRecomposer(DeskMotionDurationScale + deskFrameClock(), lifecycle)
        setContent(parent = composition) {
            DeskOneApp(container)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readNotificationIntent(intent)
        consumeNotificationIntent()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        // 复用当前页面的返回栈，根页面没有可退层级时不退出应用。
        if (event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE && event.hasNoModifiers() &&
            onBackPressedDispatcher.hasEnabledCallbacks()
        ) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                onBackPressedDispatcher.onBackPressed()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyShortcut(keyCode: Int, event: android.view.KeyEvent): Boolean =
        container.graph?.takeIf { it.initialization.revealed.value }?.handleShortcut(event, currentFocus?.findFocus() is com.termux.view.TerminalView) == true || super.onKeyShortcut(keyCode, event)

    override fun onStart() {
        super.onStart()
        inForeground = true
        BackgroundTaskNotifier.onForegroundChanged(true)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // 权限可能在设置页关闭后、直接从系统页面授予或撤销：回前台统一核对，全盘挂载的变更由控制器按需重启主机应用。
        container.graph?.features?.refreshFullAccess()
        container.graph?.agent?.usb?.onForeground(true)
        com.mio.usb.UsbNotice.clear(this)
        consumeNotificationIntent()
        requestNotificationPermissionWhenReady()
    }

    override fun onPause() {
        resumed = false
        container.graph?.agent?.usb?.onForeground(false)
        super.onPause()
    }

    override fun onStop() {
        inForeground = false
        BackgroundTaskNotifier.onForegroundChanged(false)
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) container.browserController.detach(destroy = true)
        super.onDestroy()
    }

    private fun readNotificationIntent(intent: Intent?) {
        val safeIntent = intent ?: return
        safeIntent.getStringExtra(com.mio.notification.TaskNotifications.EXTRA_RUN)?.let {
            pendingTaskRun = it
            safeIntent.removeExtra(com.mio.notification.TaskNotifications.EXTRA_RUN)
        }
        val threadId = safeIntent.getStringExtra(DeskNotifications.EXTRA_THREAD_ID)?.takeIf { it.isNotBlank() } ?: return
        pendingNotificationThreadId = threadId
        pendingNotificationRetry = DeskNotifications.takeRetry(threadId, safeIntent.getStringExtra(DeskNotifications.EXTRA_QUICK_RETRY))
        // 读完即清掉 extra，避免 Activity 重建时重复跳转或重复重试。
        safeIntent.removeExtra(DeskNotifications.EXTRA_THREAD_ID)
        safeIntent.removeExtra(DeskNotifications.EXTRA_QUICK_RETRY)
    }

    /** 打开通知对应的线程；等初始化完成并显示工作台后再消费。 */
    private fun consumeNotificationIntent() {
        val graph = container.graph ?: return
        if (!graph.initialization.revealed.value) return
        pendingTaskRun?.let { com.mio.task.TaskNavigation.fromNotification(graph, it) }
        pendingTaskRun = null
        val threadId = pendingNotificationThreadId ?: return
        pendingNotificationThreadId = null
        val retry = pendingNotificationRetry
        pendingNotificationRetry = null
        val thread = graph.threads.thread(threadId) ?: return
        if (thread.archived) return
        graph.threads.selectThread(threadId)
        graph.shell.revealChat()
        if (retry != null && retry == thread.retryMessageId() && threadId !in graph.agent.runningThreads.value) {
            graph.agent.retrySend(threadId, retry)
        }
    }

    /** 初始化完成后请求一次通知权限（Android 13+）；用户拒绝后不再反复询问。 */
    private fun requestNotificationPermissionWhenReady() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!resumed) return
        if (container.graph == null) return
        if (isFinishing || isDestroyed) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (!NotificationPermission.needsRequest(this)) return
        NotificationPermission.requestIfNeeded(this, notificationPermission)
    }

    companion object {
        @Volatile
        var inForeground: Boolean = false
    }
}