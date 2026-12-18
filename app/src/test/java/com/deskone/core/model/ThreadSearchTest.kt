package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadSearchTest {
    private fun thread(id: String, title: String, content: String = "", updatedAt: Long = 1L) = ChatThread(
        id = id, projectId = "root-workspace", title = title,
        messages = if (content.isBlank()) emptyList() else listOf(ChatMessage("m-$id", MessageRole.USER, content)),
        updatedAt = updatedAt,
    )

    @Test fun searchesTitleAndMessageContentWithSnippet() {
        val threads = listOf(
            thread("a", "生成演示文稿", "帮我制作一个关于高效沟通的 PPT", 10L),
            thread("b", "普通对话", "没有相关内容", 20L),
            thread("c", "沟通技巧", "", 30L),
        )
        val hits = ThreadSearch.search(threads, "沟通")
        assertEquals(listOf("c", "a"), hits.map { it.thread.id })
        assertNull(hits[0].snippet)
        val snippet = hits[1].snippet.orEmpty()
        assertTrue(snippet.contains("高效沟通"))
        assertEquals("m-a", hits[1].messageId)
    }

    @Test fun blankQueryReturnsEmptyAndLongContentSnippetStaysBounded() {
        assertTrue(ThreadSearch.search(listOf(thread("a", "标题")), "  ").isEmpty())
        val text = "前".repeat(200) + "关键内容" + "后".repeat(200)
        val snippet = ThreadSearch.snippet(text, "关键内容", radius = 12)
        assertTrue(snippet.contains("关键内容"))
        assertTrue(snippet.length <= 12 + 4 + 12 + 2)
        assertTrue(snippet.startsWith("…") && snippet.endsWith("…"))
    }

    @Test fun searchIsCaseInsensitiveAndHonorsLimit() {
        val threads = (0 until 8).map { thread("t$it", "Codex 任务 $it", updatedAt = it.toLong()) }
        val hits = ThreadSearch.search(threads, "codex", limit = 5)
        assertEquals(5, hits.size)
        assertEquals("t7", hits.first().thread.id)
    }
}
