package com.mio.state

import com.mio.core.model.ChatMessage
import com.mio.core.model.ChatThread
import com.mio.core.model.MessageRole
import org.junit.Assert.*
import org.junit.Test

class ConversationExcerptTest {
    private val thread = ChatThread("id", "project", "项目(1)", listOf(
        ChatMessage("u", MessageRole.USER, "目标", nativeAnchor = "old"),
        ChatMessage("a", MessageRole.ASSISTANT, "正文", thinking = "过程"),
        ChatMessage("next", MessageRole.USER, "待编辑"),
    ))

    @Test fun 编辑不保留被替换的消息或旧锚点() {
        val history = thread.retainHistory("next")
        assertEquals(listOf("目标", "正文"), history.map { it.content })
        assertTrue(history.all { it.retained && it.nativeAnchor == null })
        assertEquals(history, visibleMessagesForWindow(history, setOf("new")))
        val excerpt = thread.excerpt("next")
        assertFalse(excerpt.contains("过程"))
        assertFalse(excerpt.contains("待编辑"))
        assertEquals("项目(1)", thread.withHostTitle("项目").title)
    }

    @Test fun 压缩保留目标及最近一轮() {
        val long = thread.copy(messages = thread.messages.take(1) +
            (1..80).map { ChatMessage("a$it", MessageRole.ASSISTANT, "内容".repeat(100) + it) })
        val excerpt = long.excerpt(compact = true)
        assertTrue(excerpt.contains("目标"))
        assertTrue(excerpt.endsWith("80"))
        assertTrue(excerpt.length < 7000)
    }
}
