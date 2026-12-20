package com.mio.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

class ExplorerMotionTest {
    @Test fun 仅对同一目录数据和过滤条件复用结果() {
        val snapshot = ExplorerSnapshot("p", "/p", setOf("src"), null, 0, 0)
        val dirs = mapOf("" to listOf(com.mio.core.model.WorkspaceFile("src", true)))
        snapshot.store(dirs, false, true, dirs)
        assertEquals(dirs, snapshot.read(dirs, false, true))
        assertEquals(null, snapshot.read(dirs, true, true))
        assertEquals(null, snapshot.read(dirs, false, false))
        assertEquals(null, snapshot.read(dirs.toMutableMap(), false, true))
    }

    @Test fun 收起后只保留可见退出行且重新展开无重复() {
        val rows = listOf("A", "A/b", "A/c", "B").map {
            ExplorerRow(it, it, 0, true, "")
        }
        val collapsed = listOf(rows.first(), rows.last())
        val moving = mergeTreeRows(rows, collapsed, setOf("A/b"))
        assertEquals(listOf("A", "A/b", "B"), moving.map { it.path })
        assertEquals(rows, mergeTreeRows(moving, rows, setOf("A/b")))
        assertEquals(collapsed, mergeTreeRows(rows, collapsed, emptySet()))
    }
}
