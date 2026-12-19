package com.deskone.ui.settings

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 工作区自动命名、系统目录名解析、移除限制与绑定方式。 */
class WorkspaceNamingTest {
    private fun project(id: String, kind: WorkspaceStorageKind) =
        Project(id, id, "/root/workspaces/$id", guestPath = "/root/workspaces/$id", storageKind = kind)

    @Test fun unnamedWorkspaceNamesIncrementSkippingBlanks() {
        assertEquals("未命名工作区", nextUnnamedWorkspaceName(emptyList()))
        assertEquals("未命名工作区", nextUnnamedWorkspaceName(listOf("", "  ", "其它")))
        assertEquals("未命名工作区 2", nextUnnamedWorkspaceName(listOf("未命名工作区")))
        assertEquals(
            "未命名工作区 4",
            nextUnnamedWorkspaceName(listOf("未命名工作区", "未命名工作区 2", "未命名工作区 3")),
        )
        assertEquals("项目 2", nextUnnamedWorkspaceName(listOf("项目"), base = "项目"))
    }

    @Test fun uniqueWorkspaceNameFallsBackAndKeepsLimit() {
        assertEquals("Docs", uniqueWorkspaceName("Docs", emptyList()))
        assertEquals("Docs 2", uniqueWorkspaceName("Docs", listOf("Docs")))
        assertEquals("Docs 3", uniqueWorkspaceName("Docs", listOf("Docs", "Docs 2")))
        assertEquals("外部工作区", uniqueWorkspaceName("  ", emptyList()))
        val long = "a".repeat(80)
        val first = uniqueWorkspaceName(long, emptyList())
        val second = uniqueWorkspaceName(long, listOf(first))
        assertTrue(first.length <= WORKSPACE_NAME_MAX_LENGTH)
        assertTrue(second.length <= WORKSPACE_NAME_MAX_LENGTH)
        assertTrue(second != first)
        assertTrue(second.endsWith(" 2"))
    }

    @Test fun workspaceNameFromTreeUriDecodesDocumentFolder() {
        assertEquals(
            "Project",
            workspaceNameFromTreeUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FProject"),
        )
        assertEquals(
            "My Docs",
            workspaceNameFromTreeUri("content://com.android.externalstorage.documents/tree/primary%3AMy%20Docs"),
        )
        assertEquals(
            "Photos",
            workspaceNameFromTreeUri("content://com.android.externalstorage.documents/tree/1234-5678%3ADCIM%2FPhotos/document/1234-5678%3ADCIM%2FPhotos"),
        )
        assertEquals(null, workspaceNameFromTreeUri(null))
        assertEquals(null, workspaceNameFromTreeUri(""))
        assertEquals(null, workspaceNameFromTreeUri("content://provider/root"))
        assertEquals(null, workspaceNameFromTreeUri("content://provider/tree/primary%3A"))
    }

    @Test fun removeAllowedOnlyForNonDefaultWorkspaceWithoutLiveThreads() {
        val active = ChatThread("t1", "local", "对话")
        val archived = active.copy(archived = true)
        assertFalse(canRemoveWorkspace(project("root-workspace", WorkspaceStorageKind.DEFAULT), emptyList()))
        assertTrue(canRemoveWorkspace(project("local", WorkspaceStorageKind.LOCAL), emptyList()))
        assertTrue(canRemoveWorkspace(project("local", WorkspaceStorageKind.LOCAL), listOf(archived)))
        assertFalse(canRemoveWorkspace(project("local", WorkspaceStorageKind.LOCAL), listOf(active)))
        assertTrue(canRemoveWorkspace(project("ws", WorkspaceStorageKind.SAF_WORKING_COPY), emptyList()))
    }

    @Test fun bindModeRespectsExistingRebindRestriction() {
        val draft = ChatThread("draft-1", "p1", "新对话")
        assertEquals(WorkspaceBindMode.MOVE, workspaceBindMode(draft))

        val withRemote = draft.copy(remoteSessionId = "codex/key")
        assertEquals(WorkspaceBindMode.BRANCH, workspaceBindMode(withRemote))

        val withMessage = draft.copy(messages = listOf(ChatMessage("m1", MessageRole.ASSISTANT, content = "完成")))
        assertEquals(WorkspaceBindMode.BRANCH, workspaceBindMode(withMessage))

        val archived = draft.copy(archived = true)
        assertEquals(WorkspaceBindMode.BRANCH, workspaceBindMode(archived))
    }
}