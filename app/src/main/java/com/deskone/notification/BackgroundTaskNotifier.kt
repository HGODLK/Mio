package com.deskone.notification

import android.content.Context
import com.deskone.AppGraph
import com.deskone.BootstrapState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用级后台提醒观察器：只订阅现有 StateFlow，不改 AgentChatController / AppContainer。
 * 由 MainActivity 启动一次（进程内幂等），在 container.scope 上持续运行到进程结束。
 */
object BackgroundTaskNotifier {
    private val started = AtomicBoolean(false)
    private val foreground = MutableStateFlow(false)

    fun start(
        context: Context,
        scope: CoroutineScope,
        bootstrap: StateFlow<BootstrapState>,
        graph: () -> AppGraph?,
    ) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        // 用 Default 调度器：线程列表在流式输出时更新频繁，扫描不应占用主线程。
        scope.launch(Dispatchers.Default) {
            bootstrap.filter { it.ready }.first()
            val current = graph() ?: return@launch
            val tracker = BackgroundTaskTracker()
            var wasForeground = false
            combine(current.threads.threads, current.agent.runningThreads, foreground) { threads, running, inForeground ->
                Triple(threads, running, inForeground)
            }.conflate().collect { (threads, running, inForeground) ->
                val signals = tracker.update(threads, running, inForeground)
                if (inForeground) {
                    if (!wasForeground) DeskNotifications.cancelAll(app)
                } else {
                    signals.forEach { signal -> DeskNotifications.post(app, signal) }
                }
                wasForeground = inForeground
            }
        }
    }

    /** MainActivity 的 onStart / onStop 同步前后台状态；进入前台时清掉未读通知。 */
    fun onForegroundChanged(inForeground: Boolean) {
        foreground.value = inForeground
    }
}