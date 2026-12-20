package com.mio.state

import com.mio.core.model.ChatThread
import com.mio.core.model.MessageRole

// 非原生会话只转交可见的历史文本，保留最初目标及最近的问答，不回放工具或恢复文件。
internal fun ChatThread.excerpt(until: String? = null, inclusive: Boolean = false, compact: Boolean = false): String {
    val end = if (until == null) messages.size else messages.indexOfFirst { it.id == until }.also { require(it >= 0) } + if (inclusive) 1 else 0
    val rows = messages.take(end).filter { it.content.isNotBlank() }
    val budget = if (compact) 6000 else 48000
    val first = rows.firstOrNull()?.content?.take(900).orEmpty()
    val body = rows.asReversed().asSequence().take(if (compact) 16 else 128).map {
        (if (it.role == MessageRole.USER) "用户：" else "助手：") + it.content.take(if (compact) 900 else 8000)
    }.toList().asReversed().joinToString("\n")
    return listOfNotNull(editContext?.takeIf { messages.none { it.retained } }?.take(1500), first.takeIf { body.length > budget || rows.size > 16 && compact },
        body.takeLast(budget).ifBlank { null }).joinToString("\n")
}

private val branchSuffix = Regex("""\(\d+\)$""")
internal fun ChatThread.keepBranchTitle(hostTitle: String?): String =
    if (hostTitle == null || branchSuffix.containsMatchIn(title)) title else hostTitle

private const val LOCAL_HISTORY = "retained:"
internal val com.mio.core.model.ChatMessage.retained: Boolean get() = id.startsWith(LOCAL_HISTORY)

internal fun ChatThread.retainHistory(until: String? = null, inclusive: Boolean = false) =
    messages.take(if (until == null) messages.size else messages.indexOfFirst { it.id == until }
        .also { require(it >= 0) } + if (inclusive) 1 else 0).map {
        if (it.retained) it else it.copy(id = LOCAL_HISTORY + java.util.UUID.randomUUID(),
            nativeAnchor = null, clientMessageId = null, streaming = false)
    }
