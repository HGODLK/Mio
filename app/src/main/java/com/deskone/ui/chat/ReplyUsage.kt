package com.deskone.ui.chat

import androidx.compose.runtime.Immutable
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ModelLabels
import com.deskone.state.LOCAL_ERROR_MESSAGE_PREFIX

/** 主机通知（错误 / 会话结束 / 压缩等）在 Transcript 里的稳定 id 形式：n + 事件序号，且没有真实开始时间。 */
private val NoticeMessageId = Regex("""n\d+""")

/**
 * 是否是真实助手回复，而不是主机通知、本地错误条或提问占位等伪助手消息。
 * 这些伪消息在 UI 上仍按助手角色渲染错误卡 / 提示 / 提问卡，但不属于“回复”，不能生成复制分叉动作或占用最近回复用量。
 */
internal fun isAssistantReplyMessage(message: ChatMessage): Boolean {
    if (message.role != MessageRole.ASSISTANT) return false
    val id = message.id
    if (id.startsWith(LOCAL_ERROR_MESSAGE_PREFIX) || id.startsWith("question-")) return false
    // 主机通知：id 为 n+事件序号且 createdAt=0；真实回合为 turn-N 或旧记录带真实时间。
    if (message.createdAt == 0L && NoticeMessageId.matches(id)) return false
    return true
}

/**
 * “最近回复”用量：只从一条已结束的助手回复里取出真实模型与主机上报的 Token，
 * 供模型选择器弹窗只读展示。不估算、不补零：两侧 Token 都为 null 时整条数据不存在。
 */
@Immutable
internal data class ReplyUsage(
    /** 已由 [ModelLabels.extractModelId] 提取的真实模型 ID；旧记录没有模型时为空串。 */
    val model: String,
    /** 主机上报的输入 Token；旧记录未上报时为 null，展示时按 0 处理。 */
    val inputTokens: Long?,
    /** 主机上报的输出 Token；旧记录未上报时为 null，展示时按 0 处理。 */
    val outputTokens: Long?,
) {
    /** 只读展示文案：保持原尾栏格式，缺的一侧按 0 展示，无模型时只保留 Token 文本。 */
    val text: String get() = formatReplyUsage(model, inputTokens, outputTokens)

    companion object {
        /** 仅当任一侧 Token 非 null 才算有数据；两侧都为 null 时返回 null，避免显示“输入 0 · 输出 0”的假数据。 */
        fun from(message: ChatMessage): ReplyUsage? {
            if (message.inputTokens == null && message.outputTokens == null) return null
            return ReplyUsage(
                model = ModelLabels.extractModelId(message.modelId),
                inputTokens = message.inputTokens,
                outputTokens = message.outputTokens,
            )
        }
    }
}

/** 按原尾栏格式拼一行用量文案：`真实模型 · 输入 N · 输出 M tokens`；无模型时只保留 Token 文本，null 侧按 0 展示。 */
internal fun formatReplyUsage(model: String, inputTokens: Long?, outputTokens: Long?): String {
    // 展示前统一再提取一次真实模型 ID：即使调用方直接构造数据，也不会把网关组合标记原样显示出来。
    val modelLabel = ModelLabels.extractModelId(model)
    val tokenText = "输入 ${inputTokens ?: 0} · 输出 ${outputTokens ?: 0} tokens"
    return listOfNotNull(modelLabel.takeIf { it.isNotBlank() }, tokenText).joinToString(" · ")
}

/**
 * 选出“最近一条已完成回复”的用量：
 * - 非运行中：取最后一条非流式真实助手回复，跳过其后的 streaming 消息与通知/错误条/提问占位。
 * - 整轮运行中：最后一条用户消息及其之后的助手消息都属于当前轮，工具间隙里的中间消息还可能继续输出，
 *   不能当成完成回复；只在最后一条用户消息之前找最近一条非流式助手消息，首轮运行中找不到则返回 null。
 * - 选中的回复没有任何 Token 数据时返回 null，不向前找更早的回复，避免把旧回复数据标成“最近回复”。
 *   伪助手消息不参与选择，因此一轮失败/通知不会把上一轮真实回复的用量吞掉。
 */
internal fun latestFinishedReplyUsage(messages: List<ChatMessage>, running: Boolean): ReplyUsage? {
    val finishedScope: List<ChatMessage> = if (running) {
        val lastUserIndex = messages.indexOfLast { it.role == MessageRole.USER }
        if (lastUserIndex <= 0) emptyList() else messages.subList(0, lastUserIndex)
    } else {
        messages
    }
    val reply = finishedScope.lastOrNull { isAssistantReplyMessage(it) && !it.streaming } ?: return null
    return ReplyUsage.from(reply)
}
