package com.deskone.core.model

/** 分叉草稿只使用可见正文，排除过程信息与未确认的请求。 */
internal fun branchDraft(messages: List<ChatMessage>, throughId: String): String? {
    val end = messages.indexOfFirst { it.id == throughId }
    if (end < 0) return null
    val parts = ArrayDeque<String>()
    var remaining = 24_000
    var omitted = false
    for (index in end downTo 0) {
        val message = messages[index]
        if (message.streaming || message.sendState != SendState.SENT) continue
        val user = message.role == MessageRole.USER
        val body = if (user) message.content else message.blocks.filterIsInstance<TextBlock>()
            .joinToString("\n\n") { it.text }.ifBlank { message.content }
        if (body.isBlank()) continue
        val label = if (user) "用户" else "助手"
        val part = "【$label】\n$body\n\n"
        if (part.length > remaining) {
            omitted = true
            if (parts.isEmpty()) {
                val tail = body.takeLast(remaining).dropWhile { it.isLowSurrogate() }
                parts.addFirst("【$label】…$tail\n\n")
            }
            break
        }
        parts.addFirst(part)
        remaining -= part.length
    }
    if (parts.isEmpty()) return null
    return buildString {
        appendLine(if (omitted) "引用原对话（较早内容已截去）" else "引用原对话")
        parts.forEach { append(it) }
        append("接下来，")
    }
}
