package com.deskone.ui

import com.deskone.core.model.ChatThread
import org.junit.Assert.*
import org.junit.Test

class ChatShortcutTest {
    private val threads = listOf(
        ChatThread("draft-1", "p", "新对话"),
        ChatThread("history", "p", "记录"),
        ChatThread("old", "p", "归档", archived = true),
        ChatThread("other", "b", "其他工作区"),
        ChatThread("last", "p", "最后一项"),
    )

    @Test fun cyclesWithinProject() {
        assertEquals("last", nextChat(threads, "p", "history") { false })
        assertEquals("history", nextChat(threads, "p", "last") { false })
        assertNull(nextChat(threads, "missing", "none") { true })
    }

    @Test fun canReturnToUnsentDraft() {
        assertEquals("draft-1", nextChat(threads, "p", "last") { true })
        assertEquals("history", nextChat(threads, "p", "draft-1") { true })
    }
}
