package com.deskone.data.terminal

import org.junit.Assert.*
import org.junit.Test

class TerminalTabsTest {
    @Test fun 新建切换关闭相互隔离() {
        val tabs = TerminalTabs()
        val a = tabs.open("甲")
        val b = tabs.create("甲")
        val c = tabs.open("乙")
        assertEquals(b, tabs.open("甲"))
        assertFalse(tabs.pick("甲", c.id))
        assertTrue(tabs.pick("甲", a.id))
        assertEquals(a, tabs.open("甲"))
        assertTrue(tabs.remove("甲", a.id))
        assertEquals(b, tabs.open("甲"))
        assertFalse(tabs.pick("甲", a.id))
        assertFalse(tabs.remove("甲", b.id))
        assertEquals(3, tabs.create("甲").number)
        assertEquals(listOf(c), tabs.entries("乙"))
    }
}
