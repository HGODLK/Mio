package com.deskone.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalScrollTest {
    @Test fun 上下滚动和新输出不越过回滚区() {
        assertEquals(-3, terminalTopRow(0, 3, 8))
        assertEquals(-8, terminalTopRow(-3, 10, 8))
        assertEquals(0, terminalTopRow(-5, -6, 8))
        assertEquals(0, terminalTopRow(0, 4, 0))
    }
}
