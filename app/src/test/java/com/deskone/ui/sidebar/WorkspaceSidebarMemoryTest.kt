package com.deskone.ui.sidebar

import com.deskone.core.model.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 工作区置顶/最近记忆与排序：稳定 ID 持久化、置顶优先、最近倒序、失效清理。 */
class WorkspaceSidebarMemoryTest {
    private class FakeStore {
        val values = linkedMapOf<String, String>()
        val writes = mutableListOf<String>()

        fun memory() = WorkspaceSidebarMemory(
            read = { key -> values[key] },
            write = { key, value -> values[key] = value; writes += key },
        )
    }

    private fun project(id: String, name: String = id) =
        Project(id, name, "/root/workspaces/$id", guestPath = "/root/workspaces/$id")

    @Test fun idListEncodingFiltersBlankAndDuplicates() {
        assertEquals("a\nb", encodeSidebarIdList(listOf(" a ", "", "b", "a", "  ")))
        assertEquals(listOf("a", "b"), decodeSidebarIdList(" a\n\nb\na ").distinct())
        assertEquals(emptyList<String>(), decodeSidebarIdList(null))
        assertEquals(emptyList<String>(), decodeSidebarIdList("   \n  "))
    }

    @Test fun pinnedOrderAndPersistenceSurviveRestart() {
        val store = FakeStore()
        val memory = store.memory()
        assertTrue(memory.pinnedIds.value.isEmpty())

        memory.setPinned("p1", true)
        memory.setPinned("p2", true)
        assertEquals(listOf("p2", "p1"), memory.pinnedIds.value)
        assertTrue(store.values.containsKey(KEY_PINNED_WORKSPACES))

        // 重复置顶不改变顺序，也不会重复写入。
        val writesBefore = store.writes.size
        memory.setPinned("p2", true)
        assertEquals(writesBefore, store.writes.size)

        val restored = store.memory()
        assertEquals(listOf("p2", "p1"), restored.pinnedIds.value)

        // 取消置顶后从持久化列表移除。
        restored.togglePinned("p2")
        assertEquals(listOf("p1"), restored.pinnedIds.value)
        assertEquals(listOf("p1"), store.memory().pinnedIds.value)
        // 空白 ID 不产生脏数据。
        restored.setPinned("  ", true)
        assertFalse(restored.pinnedIds.value.any { it.isBlank() })
    }

    @Test fun recentMovesToFrontDeduplicatesAndCaps() {
        val store = FakeStore()
        val memory = store.memory()
        memory.rememberRecent("a")
        memory.rememberRecent("b")
        memory.rememberRecent("a")
        assertEquals(listOf("a", "b"), memory.recentIds.value)

        (1..RECENT_WORKSPACE_LIMIT + 3).forEach { memory.rememberRecent("w$it") }
        assertEquals(RECENT_WORKSPACE_LIMIT, memory.recentIds.value.size)
        assertEquals("w${RECENT_WORKSPACE_LIMIT + 3}", memory.recentIds.value.first())
        assertFalse("a" in memory.recentIds.value)

        // 重复选中最近项不写盘。
        val writesBefore = store.writes.size
        memory.rememberRecent(memory.recentIds.value.first())
        assertEquals(writesBefore, store.writes.size)
        assertEquals(memory.recentIds.value.take(3), store.memory().recentIds.value.take(3))
    }

    @Test fun pruneAndForgetDropMissingWorkspaceIds() {
        val store = FakeStore()
        val memory = store.memory()
        memory.setPinned("p1", true)
        memory.setPinned("p2", true)
        memory.rememberRecent("p2")
        memory.rememberRecent("p3")
        memory.rememberRecent("p4")

        memory.prune(listOf("p1", "p3"))
        assertEquals(listOf("p1"), memory.pinnedIds.value)
        assertEquals(listOf("p3"), memory.recentIds.value)
        assertEquals(listOf("p1"), store.memory().pinnedIds.value)
        assertEquals(listOf("p3"), store.memory().recentIds.value)

        // 自定义顺序里失效的工作区也被清理。
        memory.move(listOf("p1", "p2", "p3"), 0, 1, pinned = false)
        assertEquals(listOf("p2", "p1", "p3"), memory.manualOrder.value)
        memory.prune(listOf("p1", "p3"))
        assertEquals(listOf("p1", "p3"), memory.manualOrder.value)

        memory.forget("p1")
        assertTrue(memory.pinnedIds.value.isEmpty())
        assertEquals(listOf("p3"), memory.recentIds.value)
        assertEquals(emptyList<String>(), store.memory().pinnedIds.value)
        assertEquals(listOf("p3"), store.memory().recentIds.value)

        memory.forget("p3")
        assertTrue(memory.recentIds.value.isEmpty())
        assertEquals(emptyList<String>(), store.memory().recentIds.value)
    }

    @Test fun manualOrderMoveReordersGroupsAndPersists() {
        val store = FakeStore()
        val memory = store.memory()
        memory.move(listOf("a", "b", "c"), 2, -1, pinned = false)
        assertEquals(listOf("a", "c", "b"), memory.manualOrder.value)
        assertEquals(listOf("a", "c", "b"), store.memory().manualOrder.value)
        // 越界移动不产生改动。
        memory.move(listOf("a", "c", "b"), 0, -1, pinned = false)
        assertEquals(listOf("a", "c", "b"), memory.manualOrder.value)

        memory.setPinned("p1", true)
        memory.setPinned("p2", true)
        memory.move(memory.pinnedIds.value, 0, 1, pinned = true)
        assertEquals(listOf("p1", "p2"), memory.pinnedIds.value)
        assertEquals(listOf("p1", "p2"), store.memory().pinnedIds.value)
    }

    @Test fun orderPutsPinnedFirstThenRecentThenOriginalOrder() {
        val projects = listOf(project("p0"), project("p1"), project("p2"), project("p3"), project("p4"))
        val ordered = orderSidebarWorkspaces(
            projects = projects,
            pinnedIds = listOf("p2", "p0", "missing", "p2"),
            recentIds = listOf("p3", "p2", "p1"),
        )
        assertEquals(listOf("p2", "p0", "p3", "p1", "p4"), ordered.map { it.id })
    }

    @Test fun recentPreviewOnlyReturnsExistingProjectsInOrder() {
        val projects = listOf(project("a"), project("b"), project("c"), project("d"))
        assertEquals(
            listOf("c", "a", "b"),
            recentWorkspaceProjects(projects, listOf("c", "missing", "a", "b", "d")).map { it.id },
        )
        assertEquals(
            listOf("c", "a"),
            recentWorkspaceProjects(projects, listOf("c", "a", "b"), limit = 2).map { it.id },
        )
        assertTrue(recentWorkspaceProjects(projects, listOf("a"), limit = 0).isEmpty())
    }
}