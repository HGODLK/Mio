package com.deskone.core.model

/** 主机回放与本地历史的合并规则：回放不能把本地旧会话截短，也不能在 ID 撞车时覆盖旧回合。 */
object ChatHistoryMerge {
    fun merge(existing: List<ChatMessage>, incoming: List<ChatMessage>): List<ChatMessage> {
        if (incoming.isEmpty()) return existing
        if (existing.isEmpty()) return incoming
        val merged = existing.toMutableList()
        fun precedingUserId(list: List<ChatMessage>, index: Int): String? {
            for (i in index - 1 downTo 0) if (list[i].role == MessageRole.USER) return list[i].id
            return null
        }
        incoming.forEachIndexed { incomingIndex, message ->
            val directIndex = merged.indexOfFirst { it.id == message.id }
            if (directIndex >= 0) {
                val old = merged[directIndex]
                val collision = message.role == MessageRole.ASSISTANT && old.role == MessageRole.ASSISTANT &&
                    precedingUserId(merged, directIndex) != precedingUserId(incoming, incomingIndex)
                if (!collision) {
                    if (old.interrupted && message.role == MessageRole.ASSISTANT &&
                        (old.toolCalls.size > message.toolCalls.size || old.thinking.length > message.thinking.length ||
                            old.blocks.size > message.blocks.size)) return@forEachIndexed
                    val anchor = message.nativeAnchor ?: old.nativeAnchor
                    merged[directIndex] = if (message.role == MessageRole.USER) message.copy(sendState = SendState.SENT, imageIds = old.imageIds.ifEmpty { message.imageIds }, nativeAnchor = anchor) else message.copy(nativeAnchor = anchor)
                    return@forEachIndexed
                }
                val stableId = "${message.id}:${message.createdAt}"
                val suffixedIndex = merged.indexOfFirst { it.id == stableId }
                val replacement = message.copy(id = stableId)
                if (suffixedIndex >= 0) merged[suffixedIndex] = replacement else merged += replacement
                return@forEachIndexed
            }
            val optimisticIndex = if (message.role == MessageRole.USER) {
                merged.indexOfFirst {
                    it.role == MessageRole.USER && it.sendState != SendState.SENT &&
                        (it.id == message.id || (message.clientMessageId != null && it.clientMessageId == message.clientMessageId))
                }
            } else -1
            if (optimisticIndex >= 0) merged[optimisticIndex] = message.copy(sendState = SendState.SENT, imageIds = merged[optimisticIndex].imageIds.ifEmpty { message.imageIds }, nativeAnchor = message.nativeAnchor ?: merged[optimisticIndex].nativeAnchor) else merged += message
        }
        return merged
    }
}
