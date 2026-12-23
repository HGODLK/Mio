package com.mio.notification

import com.mio.core.model.AgentTask
import com.mio.core.model.ChatThread
import com.mio.core.model.ErrorCategory
import com.mio.core.model.ErrorClassifier
import com.mio.core.model.GateStatus
import com.mio.core.model.MessageRole
import com.mio.core.model.SendState
import com.mio.core.model.TaskPhase
import com.mio.state.ThreadSubagentState

/** 后台提醒的触发原因：任务完成 / 失败 / 等待授权 / 等待回答。 */
enum class BackgroundSignalKind { COMPLETED, FAILED, APPROVAL, QUESTION }

/**
 * 一条应发系统通知的信号。
 * 只携带线程 id、类型、错误大类与是否可快速重试，不携带对话标题、正文、路径或原始错误，避免通知泄露隐私。
 */
data class BackgroundTaskSignal(
    val threadId: String,
    val kind: BackgroundSignalKind,
    val errorCategory: ErrorCategory? = null,
    val quickRetryAvailable: Boolean = false,
    val retryMessageId: String? = null,
)

/**
 * 纯逻辑的后台任务跟踪器（不依赖 Android，便于 JVM 单测）：
 * - 只在前台之外的运行 -> 结束转换时给出完成/失败信号，每条线程每次转换只提醒一次；
 * - 后台期间新出现的待授权/待回答请求每个只提醒一次；回到前台后重置去重，仍在等待的下次切后台会再提醒；
 * - 归档线程、被中断的回合与无法确认结果的线程不发“已完成”通知。
 */
class BackgroundTaskTracker {
    private var running: Set<String> = emptySet()
    private var started = false
    private val notifiedGates = LinkedHashSet<String>()

    fun update(
        threads: List<ChatThread>,
        runningNow: Set<String>,
        foreground: Boolean,
        children: Map<String, ThreadSubagentState> = emptyMap(),
        /** 由任务中心跟踪的会话：回合结束不等于任务完成，由任务自己提醒。 */
        tracked: Set<String> = emptySet(),
    ): List<BackgroundTaskSignal> {
        if (foreground) {
            running = runningNow
            started = true
            notifiedGates.clear()
            return emptyList()
        }
        val byId = threads.associateBy { it.id }
        val pendingGates = ArrayList<PendingGate>()
        for (thread in threads) {
            if (thread.archived) continue
            for (child in children[thread.id]?.items.orEmpty()) {
                for (gate in child.pendingApprovals) {
                    pendingGates += PendingGate(thread.id, BackgroundSignalKind.APPROVAL, "approval:${thread.id}:${gate.id}")
                }
                for (question in child.pendingQuestions) {
                    pendingGates += PendingGate(thread.id, BackgroundSignalKind.QUESTION, "question:${thread.id}:${question.eventId}")
                }
            }
            for (message in thread.messages) {
                val gate = message.safetyGate
                if (gate != null && gate.status == GateStatus.PENDING) {
                    pendingGates += PendingGate(thread.id, BackgroundSignalKind.APPROVAL, "approval:${thread.id}:${gate.id}")
                }
                val question = message.questionGate
                if (question != null && question.status == GateStatus.PENDING) {
                    pendingGates += PendingGate(thread.id, BackgroundSignalKind.QUESTION, "question:${thread.id}:${question.eventId}")
                }
            }
        }
        val activeGateKeys = pendingGates.mapTo(HashSet()) { it.key }
        notifiedGates.retainAll(activeGateKeys)

        if (!started) {
            // 首次观察时补齐基线，不把跟踪器启动前就存在的状态当成新事件。
            running = runningNow
            started = true
            pendingGates.forEach { notifiedGates += it.key }
            return emptyList()
        }

        val signals = ArrayList<BackgroundTaskSignal>()
        val finished = running - runningNow
        if (finished.isNotEmpty()) {
            for (threadId in finished) {
                val thread = byId[threadId] ?: continue
                if (thread.archived || threadId in tracked) continue
                val last = thread.messages.lastOrNull()
                // 被中断/停止的回合不算“已完成”，避免发出误导通知。
                if (last?.interrupted == true) continue
                when (AgentTask.of(thread, false).phase) {
                    TaskPhase.DONE -> signals += BackgroundTaskSignal(threadId, BackgroundSignalKind.COMPLETED)
                    TaskPhase.FAILED -> signals += BackgroundTaskSignal(
                        threadId = threadId,
                        kind = BackgroundSignalKind.FAILED,
                        errorCategory = ErrorClassifier.classify(lastErrorText(thread)),
                        quickRetryAvailable = thread.retryMessageId() != null,
                        retryMessageId = thread.retryMessageId(),
                    )
                    else -> Unit
                }
            }
        }
        for (gate in pendingGates) {
            if (!notifiedGates.add(gate.key)) continue
            signals += BackgroundTaskSignal(gate.threadId, gate.kind)
        }
        running = runningNow
        return signals
    }

    private data class PendingGate(val threadId: String, val kind: BackgroundSignalKind, val key: String)

    private fun lastErrorText(thread: ChatThread): String =
        thread.messages.lastOrNull()?.error
            ?: thread.messages.lastOrNull { !it.error.isNullOrBlank() }?.error.orEmpty()

}

// 旧回合的失败消息不能被下一轮的通知重发。
internal fun ChatThread.retryMessageId(): String? =
    messages.lastOrNull { it.role == MessageRole.USER }
        ?.takeIf { it.sendState == SendState.FAILED }?.id
