package com.deskone.core.model

/** 会话搜索纯逻辑：标题与消息正文都能命中，并返回正文附近的简短片段。 */
object ThreadSearch {
    data class Hit(val thread: ChatThread, val messageId: String?, val snippet: String?)

    fun search(threads: List<ChatThread>, query: String, limit: Int = 60): List<Hit> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return threads.asSequence().mapNotNull { thread ->
            when {
                thread.title.contains(needle, ignoreCase = true) -> Hit(thread, null, null)
                else -> {
                    val message = thread.messages.firstOrNull {
                        it.content.contains(needle, ignoreCase = true) || it.thinking.contains(needle, ignoreCase = true)
                    }
                    if (message == null) null else {
                        val source = if (message.content.contains(needle, ignoreCase = true)) message.content else message.thinking
                        Hit(thread, message.id, snippet(source, needle))
                    }
                }
            }
        }.sortedByDescending { it.thread.updatedAt }.take(limit).toList()
    }

    fun snippet(text: String, query: String, radius: Int = 28): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        val index = flat.indexOf(query, ignoreCase = true)
        if (index < 0) return flat.take(radius * 2).let { if (flat.length > it.length) "$it…" else it }
        val start = (index - radius).coerceAtLeast(0)
        val end = (index + query.length + radius).coerceAtMost(flat.length)
        return buildString {
            if (start > 0) append('…')
            append(flat.substring(start, end))
            if (end < flat.length) append('…')
        }
    }
}
