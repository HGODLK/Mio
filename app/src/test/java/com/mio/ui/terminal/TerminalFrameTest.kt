package com.mio.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalFrameTest {
    @Test fun 光标被遮住时才上移() {
        // 20 行，每行 10px，可视区缩到 100px。
        assertEquals(0, cursorShift(3, 20, 200, 100))
        assertEquals(50, cursorShift(14, 20, 200, 100))
        assertEquals(100, cursorShift(19, 20, 200, 100))
        assertEquals(0, cursorShift(19, 20, 200, 240))
    }

    @Test fun 只改行数时顶行内容不变() {
        // 缩小 5 行后历史多 5 行，顶行仍是同一行。
        assertEquals(-15, keptTopRow(-10, 100, 24, 105, 19, true))
        assertEquals(-5, keptTopRow(-10, 100, 24, 95, 29, true))
        assertEquals(0, keptTopRow(0, 100, 24, 105, 19, true))
    }

    @Test fun 改列数时按比例保持并不越界() {
        assertEquals(-125, keptTopRow(-50, 100, 100, 200, 100, false))
        assertEquals(-200, keptTopRow(-100, 100, 100, 200, 100, false))
        assertEquals(0, keptTopRow(-1, 100, 24, 0, 24, true))
    }
}
