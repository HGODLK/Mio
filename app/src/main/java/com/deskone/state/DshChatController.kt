package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** DSH 会话入口。协议层接入前只保留界面状态骨架，不调用任何自研模型接口。 */
class DshChatController(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
) {
    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    fun send(threadId: String, rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val user = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = MessageRole.USER,
            content = text,
        )
        val assistant = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = MessageRole.ASSISTANT,
            error = "引擎未连接",
        )
        threads.updateThread(threadId, persistNow = true) { thread ->
            thread.copy(
                title = if (thread.title == "新对话" || thread.title.isBlank()) text.replace(Regex("\\s+"), " ").take(24) else thread.title,
                contextTrayVisible = false,
                messages = thread.messages + user + assistant,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    fun stop() {
        _activeThreadId.value = null
    }

    fun approveGate(gateId: String) = resolveGate(gateId, GateStatus.APPROVED)

    fun denyGate(gateId: String) = resolveGate(gateId, GateStatus.DENIED)

    private fun resolveGate(gateId: String, status: GateStatus) {
        threads.threads.value.forEach { thread ->
            if (thread.messages.any { it.safetyGate?.id == gateId }) {
                threads.updateThread(thread.id, persistNow = true) { current ->
                    current.copy(
                        messages = current.messages.map { message ->
                            if (message.safetyGate?.id == gateId) message.copy(safetyGate = message.safetyGate.copy(status = status)) else message
                        },
                    )
                }
            }
        }
    }
}
