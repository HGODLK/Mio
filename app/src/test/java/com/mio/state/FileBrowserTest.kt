package com.mio.state

import com.mio.data.workspace.WorkspaceScanner
import com.mio.ui.storage.folderTarget
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileBrowserTest {
    @Test fun selectionHasPriorityOverParent() {
        val parent = "/mnt/shared/MuMuShared"
        val child = "$parent/测试"
        assertEquals(child, folderTarget(parent, child))
        assertEquals(parent, folderTarget(parent, null))
        assertNull(folderTarget(null, child))
    }

    @Test fun temporaryRootsKeepSeparateEditorIdentities() {
        val first = browsingDirectory("/mnt/shared/MuMuShared/测试")
        val second = browsingDirectory("/storage/emulated/0/测试")
        assertTrue(first.browserOnly)
        assertNull(first.sourceTreeUri)
        assertNotEquals(first.id, second.id)
        assertEquals(first, browsingDirectory("/mnt/shared/MuMuShared/测试/"))
        assertTrue(runCatching { browsingDirectory("/mnt/shared/private_shared") }.isFailure)
        assertTrue(runCatching { browsingDirectory("/storage/emulated/0/Android/data/test") }.isFailure)
    }

    @Test fun missingDirectoryIsNotEmptyDirectory() {
        val root = Files.createTempDirectory("mio-tree").toFile()
        try {
            assertTrue(WorkspaceScanner.listChildren(root).isEmpty())
            assertTrue(runCatching { WorkspaceScanner.listChildren(root, "missing") }.isFailure)
            root.resolve("sample.txt").writeText("hello")
            assertEquals("sample.txt", WorkspaceScanner.listChildren(root).single().relativePath)
        } finally {
            root.deleteRecursively()
        }
    }
}
