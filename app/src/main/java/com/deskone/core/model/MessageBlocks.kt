package com.deskone.core.model

/**
 * 助手消息内部的有序内容块。每个块有稳定标识，流式更新只替换对应块，
 * 不用再把所有思考、工具和正文合并成三个固定字段。
 */
sealed interface MessageContentBlock {
    val id: String
}

data class ReasoningBlock(
    override val id: String,
    val text: String,
    /** 只统计这一段思考自身的实际持续时间；未知时为 0，不借用整个回合耗时。 */
    val durationMs: Long = 0L,
    val running: Boolean = false,
    val startedAtMs: Long = 0L,
) : MessageContentBlock

data class TextBlock(
    override val id: String,
    val text: String,
) : MessageContentBlock

data class ToolCallBlock(
    override val id: String = "tool:${tool.id}",
    val tool: ToolCallState,
) : MessageContentBlock

data class ApprovalBlock(
    override val id: String,
    val gate: SafetyGateState,
) : MessageContentBlock

data class QuestionBlock(
    override val id: String,
    val gate: QuestionGateState,
) : MessageContentBlock

data class ErrorBlock(
    override val id: String,
    val message: String,
) : MessageContentBlock

enum class SendState { SENT, SENDING, ACCEPTED, FAILED, UNKNOWN }

/** 从旧记录迁移时恢复此前的展示顺序：思考 → 工具 → 正文。新事件保留真实顺序。 */
fun legacyMessageBlocks(message: ChatMessage): List<MessageContentBlock> {
    if (message.blocks.isNotEmpty()) return message.blocks
    if (message.role != MessageRole.ASSISTANT) return emptyList()
    val out = ArrayList<MessageContentBlock>()
    if (message.thinking.isNotEmpty()) {
        out += ReasoningBlock(
            id = "legacy:reasoning:${message.id}",
            text = message.thinking,
            durationMs = message.thinkingDurationMs,
            running = false,
        )
    }
    message.toolCalls.forEach { out += ToolCallBlock(tool = it) }
    if (message.content.isNotEmpty()) out += TextBlock("legacy:text:${message.id}", message.content)
    message.safetyGate?.let { out += ApprovalBlock("gate:${it.id}", it) }
    message.questionGate?.let { out += QuestionBlock("question:${it.eventId}", it) }
    message.error?.let { out += ErrorBlock("error:${message.id}", it) }
    return out
}
