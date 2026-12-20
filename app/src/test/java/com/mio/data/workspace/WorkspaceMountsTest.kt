package com.mio.data.workspace

import com.mio.core.model.Project
import com.mio.core.model.WorkspaceStorageKind
import org.junit.Assert.*
import org.junit.Test

class WorkspaceMountsTest {
    private val path = "/mnt/shared/MuMuShared/测试"
    private val project = Project("test", "测试", path, guestPath = path, storageKind = WorkspaceStorageKind.DEVICE_DIRECT)

    @Test fun scopedMountOnlyIncludesSelectedDirectoryAndLegacyAlias() {
        val other = project.copy(id = "other", guestPath = "/storage/emulated/0/Pictures")
        val projects = listOf(project, other)
        assertEquals(listOf(path, "$path:/root/workspaces/test"), workspaceBinds(projects, "test", false) { true })
        assertTrue(workspaceBinds(projects, "root", false) { true }.isEmpty())
        assertTrue(workspaceBinds(projects, "test", false) { false }.isEmpty())
        assertEquals("/storage/emulated/0/Pictures", workspaceBinds(projects, "other", false) { true }.first())
    }

    @Test fun rejectRestrictedAndAmbiguousMountArguments() {
        for (bad in listOf("$path:/etc", "$path/../other", "/storage/emulated/0/Android/data", "$path!")) {
            assertTrue(workspaceBinds(listOf(project.copy(guestPath = bad)), "test", false) { true }.isEmpty())
        }
        assertTrue(workspaceBinds(listOf(project.copy(browserOnly = true)), "test", false) { true }.isEmpty())
    }

    @Test fun changingScopeOrLegacyAliasNeedsNewMount() {
        val active = WorkspaceMount.expected(false, project)
        assertNotEquals(active, WorkspaceMount.expected(false, project.copy(id = "other")))
        assertNotEquals(active, WorkspaceMount.expected(false, null))
        assertNotEquals(active, WorkspaceMount.expected(true, project))
        assertEquals(active, WorkspaceMount.expected(false, project.copy(name = "renamed")))
    }

    @Test fun knownMuMuVolumeUsesRealSharedPath() {
        val uuid = "41217664-9172-527a-b3d5-edabb50a7d69"
        assertEquals(path, volumeDirectory("$uuid:测试", "/storage/emulated/0", mapOf(uuid to "/storage/$uuid")))
    }
}
