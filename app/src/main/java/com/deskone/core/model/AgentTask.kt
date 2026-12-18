package com.deskone.core.model

internal enum class TaskPhase(val label: String) {
    APPROVAL("等待审批"), QUESTION("等待回答"), RUNNING("运行中"), FAILED("异常"),
    UNKNOWN("待核对"), DONE("已完成"), IDLE("空闲"),
}

internal data class AgentTask(
    val thread: ChatThread,
    val phase: TaskPhase,
    val gate: SafetyGateState? = null,
    val question: QuestionGateState? = null,
) {
    companion object {
        fun of(thread: ChatThread, running: Boolean): AgentTask {
            val last = thread.messages.lastOrNull()
            if (running) {
                val pending = thread.messages.lastOrNull {
                    it.safetyGate?.status == GateStatus.PENDING || it.questionGate?.status == GateStatus.PENDING
                }
                val gate = pending?.safetyGate?.takeIf { it.status == GateStatus.PENDING }
                val question = pending?.questionGate?.takeIf { it.status == GateStatus.PENDING }
                val phase = when {
                    gate != null -> TaskPhase.APPROVAL
                    question != null -> TaskPhase.QUESTION
                    else -> TaskPhase.RUNNING
                }
                return AgentTask(thread, phase, gate, question)
            }
            val phase = when {
                last == null -> TaskPhase.IDLE
                last.sendState == SendState.FAILED || last.error != null -> TaskPhase.FAILED
                last.streaming || last.role == MessageRole.USER || last.safetyGate?.status == GateStatus.PENDING ||
                    last.questionGate?.status == GateStatus.PENDING -> TaskPhase.UNKNOWN
                last.toolCalls.lastOrNull()?.status in setOf(ToolCallStatus.FAILED, ToolCallStatus.INTERRUPTED) &&
                    last.content.isBlank() -> TaskPhase.FAILED
                else -> TaskPhase.DONE
            }
            return AgentTask(thread, phase)
        }
    }
}
