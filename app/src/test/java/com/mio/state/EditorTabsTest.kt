package com.mio.state

import org.junit.Assert.*
import org.junit.Test

class EditorTabsTest {
    @Test fun reorderKeepsSelectionAndDraft() {
        val tabs = EditorTabs()
        listOf("a", "b", "c").forEach(tabs::open)
        tabs.edit("a", "dirty", "original", "hash")
        tabs.move("a", 2)
        assertEquals(listOf("b", "c", "a"), tabs.openPaths)
        assertEquals("c", tabs.current)
        assertEquals("dirty", tabs.draft("a")?.text)
    }

    @Test fun editingVisibleTabDuringLoadDoesNotChangeDestinationDraft() {
        val tabs = EditorTabs()
        tabs.open("a")
        tabs.open("b")
        tabs.edit("a", "typing", "original", "hash-a")
        assertNull(tabs.draft("b"))
        assertEquals("b", tabs.current)
        assertEquals("hash-a", tabs.draft("a")?.hash)
        assertFalse(tabs.close("a"))
    }

    @Test fun retainsDraftAndOriginalHashAcrossSwitches() {
        val tabs = EditorTabs()
        tabs.open("a")
        tabs.edit("a", "local", "disk", "hash")
        tabs.open("b")
        assertFalse(tabs.close("a"))
        assertEquals("b", tabs.current)
        assertTrue(tabs.close("b"))
        assertEquals("a", tabs.current)
        assertEquals(EditorTabs.Draft("local", "disk", "hash"), tabs.draft("a"))
        tabs.edit("a", "local", "local", "new")
        assertTrue(tabs.close("a"))
        assertNull(tabs.current)
    }

    @Test fun discardOnlyTouchesOneDocument() {
        val tabs = EditorTabs()
        listOf("a/x", "b/x").forEach {
            tabs.open(it)
            tabs.edit(it, "new", "old", "hash")
        }
        tabs.open("a/x")
        tabs.discard("a/x")
        assertEquals(listOf("a/x", "b/x"), tabs.openPaths)
        assertEquals(setOf("b/x"), tabs.dirtyPaths)
    }

    @Test fun restoreKeepsOrderDedupAndFallsBackToLastTab() {
        val tabs = EditorTabs.restored(listOf("a/x", "b/x", "a/x", " "), "missing")
        assertEquals(listOf("a/x", "b/x"), tabs.openPaths)
        assertEquals("b/x", tabs.current)
        assertTrue(tabs.dirtyPaths.isEmpty())

        tabs.restore(listOf("c/x", "d/x"), "c/x")
        assertEquals(listOf("c/x", "d/x"), tabs.openPaths)
        assertEquals("c/x", tabs.current)

        tabs.restore(emptyList(), "c/x")
        assertTrue(tabs.openPaths.isEmpty())
        assertNull(tabs.current)
    }
}
