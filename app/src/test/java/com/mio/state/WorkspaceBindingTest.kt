package com.mio.state

import com.mio.core.model.ChatThread
import com.mio.core.model.Project
import com.mio.core.model.ChatMessage
import com.mio.core.model.MessageRole
import com.mio.core.storage.ConversationCodec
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

    @Test fun sameDirectoryNeverChoosesAnOwnerByOrder() {
        val a = Project("one", "测试", "", guestPath = "/mnt/shared/Test")
        val b = a.copy(id = "two", guestPath = "/mnt/shared/Test/")
        val root = a.copy(id = "root", guestPath = "/mnt/shared")
        for (projects in listOf(listOf(a, b, root), listOf(root, b, a))) {
            assertNull(projects.importProjectId("/mnt/shared/Test", "home"))
            assertNull(projects.importProjectId("/mnt/shared/Test/src", "home"))
            assertEquals("root", projects.importProjectId("/mnt/shared/Test2", "home"))
            assertEquals("home", projects.importProjectId("/other", "home"))
        }
        assertEquals("two", listOf(root, b).importProjectId("/mnt/shared/Test/src", "home"))
    }

    @Test fun deletingOneOwnerDoesNotCloseTheSurvivor() {
        val a = first.copy(remoteSessionId = "dsh/key")
        val b = other.copy(remoteSessionId = "dsh/key")
        assertTrue(listOf(a, b).hasOtherOwner("dsh/key", a.id))
        assertFalse(listOf(a, other).hasOtherOwner("dsh/key", a.id))
        assertEquals(b, listOf(b).workspaceThread("two", a.id))
    }

    @Test fun lateReleaseCannotClearReplacementOrPromotedSession() {
        val draft = first.copy(id = "draft-a", prepared = true, remoteSessionId = "dsh/new")
        assertSame(draft, draft.releaseDraftKey("dsh/old"))
        val promoted = draft.copy(prepared = false)
        assertSame(promoted, promoted.releaseDraftKey("dsh/new"))
        val released = draft.releaseDraftKey("dsh/new")
        assertTrue(released.isDraft)
        assertNull(released.remoteSessionId)
        assertFalse(released.prepared)
    }

    @Test fun onlyRecoverPreparedDraftWithSoleCloseNotice() {
        val notice = ChatMessage("n1", MessageRole.ASSISTANT, "会话已关闭", createdAt = 0L)
        val broken = first.copy(id = "draft-a", prepared = true, remoteSessionId = "dsh/key", messages = listOf(notice))
        assertTrue(broken.restoreClosedDraft().isDraft)
        val formal = broken.copy(prepared = false)
        assertSame(formal, formal.restoreClosedDraft())
        val history = broken.copy(messages = listOf(notice.copy(role = MessageRole.USER), notice))
        assertSame(history, history.restoreClosedDraft())
    }
}
