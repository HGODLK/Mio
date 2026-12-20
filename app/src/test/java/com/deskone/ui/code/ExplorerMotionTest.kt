package com.deskone.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

class ExplorerMotionTest {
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
