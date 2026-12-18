package com.deskone.core.model

/** 一轮对话：用户提问与其后的助手回复（回复可能仍在流式生成）。 */
data class ChatTurn(
    val index: Int,
    val user: ChatMessage?,
    val assistant: ChatMessage?,
    /** 该轮第一条消息在 messages 中的下标，用于点击标尺时定位列表。 */
    val startMessageIndex: Int,
) {
    val question: String get() = user?.content.orEmpty()
    val answer: String get() = assistant?.content.orEmpty()
    val questionChars: Int get() = question.length
    val answerChars: Int get() = answer.length
    val thinkingMs: Long get() = assistant?.thinkingDurationMs ?: 0L
    val thinkingChars: Int get() = assistant?.thinking?.length ?: 0
    val toolCallCount: Int get() = assistant?.toolCalls?.size ?: 0
    val modelId: String get() = assistant?.modelId.orEmpty()
    val streaming: Boolean get() = assistant?.streaming == true
    val failed: Boolean get() = assistant?.error != null
}

/** 线程级对话轮次统计，供轮次标尺与悬停详情卡使用。 */
data class TurnStatsSummary(
    val turns: List<ChatTurn>,
    val totalMessages: Int,
    val questionChars: Int,
    val answerChars: Int,
    val thinkingMs: Long,
    val toolCallCount: Int,
) {
    val turnCount: Int get() = turns.size
    val maxAnswerChars: Int get() = turns.maxOfOrNull { it.answerChars } ?: 0
    val averageAnswerChars: Int get() = if (turns.isEmpty()) 0 else answerChars / turns.size
}

/** 把消息序列归并成"用户提问 + 助手回复"的轮次，并汇总体量数据。 */
object TurnStatsCalculator {
    fun summarize(messages: List<ChatMessage>): TurnStatsSummary {
        val turns = mutableListOf<ChatTurn>()
        var questionChars = 0
        var answerChars = 0
        var thinkingMs = 0L
        var toolCallCount = 0
        var lastTurn: ChatTurn? = null

        messages.forEachIndexed { position, message ->
            when (message.role) {
                MessageRole.USER -> {
                    val turn = ChatTurn(
                        index = turns.size,
                        user = message,
                        assistant = null,
                        startMessageIndex = position,
                    )
                    turns += turn
                    lastTurn = turn
                    questionChars += message.content.length
                }
                MessageRole.ASSISTANT -> {
                    val current = lastTurn
                    val updated = if (current != null && current.assistant == null) {
                        current.copy(assistant = message).also { turns[turns.lastIndex] = it }
                    } else {
                        ChatTurn(
                            index = turns.size,
                            user = null,
                            assistant = message,
                            startMessageIndex = position,
                        ).also { turns += it }
                    }
                    lastTurn = updated
                    answerChars += message.content.length
                    thinkingMs += message.thinkingDurationMs
                    toolCallCount += message.toolCalls.size
                }
            }
        }
        return TurnStatsSummary(
            turns = turns,
            totalMessages = messages.size,
            questionChars = questionChars,
            answerChars = answerChars,
            thinkingMs = thinkingMs,
            toolCallCount = toolCallCount,
        )
    }
}
