package com.mio.ui.office

import org.junit.Assert.assertEquals
import org.junit.Test

class CellRangeTest {
    @Test fun reversedSelectionKeepsEmptyCells() {
        val rows = listOf(listOf("名称", "数值"), listOf("苹果"))
        assertEquals("名称\t数值\n苹果\t", CellRange(1 to 1, 0 to 0).text(rows))
        assertEquals("数值", CellRange(0 to 1, 0 to 1).text(rows))
    }
}
