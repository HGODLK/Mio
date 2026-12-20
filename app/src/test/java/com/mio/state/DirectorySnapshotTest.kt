package com.mio.state

import com.mio.core.model.WorkspaceFile
import org.junit.Assert.*
import org.junit.Test

class DirectorySnapshotTest {
    @Test fun refreshPreservesUnchangedSubtreesAndPrunesOnlyDeletedPaths() {
        val root = listOf(WorkspaceFile("src", true), WorkspaceFile("src2", true))
        val child = listOf(WorkspaceFile("src/main", true))
        val tree = mapOf("" to root, "src" to child, "src/main" to emptyList(), "src2" to emptyList())
        assertSame(tree, tree.refreshBranch("", root))
        val changed = tree.refreshBranch("", root.map { it.copy(lastModifiedMs = 1) })
        assertSame(child, changed["src"])
        assertEquals(setOf("", "src2"), changed.refreshBranch("", root.drop(1)).keys)
    }
}
