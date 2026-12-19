package com.deskone.state

import com.deskone.core.model.ChatThread
import com.deskone.core.storage.ConversationCodec
import org.junit.Assert.*
import org.junit.Test

class WorkspaceBindingTest {
    private val first = ChatThread("a", "one", "A", updatedAt = 1)
    private val recent = ChatThread("b", "one", "B", updatedAt = 2)
    private val other = ChatThread("c", "two", "C", updatedAt = 3)

    @Test fun backgroundUpdatesDoNotStealSelection() {
        val threads = listOf(first, recent, other)
        assertEquals(first, threads.workspaceThread("one", "a"))
        assertEquals(recent, threads.workspaceThread("one", "c"))
        assertNull(threads.workspaceThread("missing", "a"))
    }

    @Test fun archivedSelectionFallsBackWithinSameWorkspace() {
        val threads = listOf(first.copy(archived = true), recent, other)
        assertEquals(recent, threads.workspaceThread("one", "a"))
    }

    @Test fun bindingSurvivesStorageAndAttachedSessionsStayPut() {
        assertTrue(first.canRebind())
        val bound = first.copy(projectId = "two", remoteSessionId = "codex/key")
        val restored = ConversationCodec.decodeThreads(ConversationCodec.encodeThreads(listOf(bound))).single()
        assertEquals("two", restored.projectId)
        assertFalse(restored.canRebind())
    }
}
