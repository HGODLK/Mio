package com.mio.usb

import org.junit.Assert.*
import org.junit.Test

class SerialPageTest {
    private val a = "1-0" to "Ch34x · 1a86:7523 · 1"
    private val b = "2-0" to "Cp21xx · 10c4:ea60 · 1"

    @Test fun 暂停时离开再回来保留画面() {
        val now = SerialTotals(version = 9, generation = 0)
        assertFalse(needsFrame(-1, now, true, SerialFrame(), true))
        assertTrue(needsFrame(-1, now, false, SerialFrame(), true))
        assertFalse(needsFrame(9, now, false, SerialFrame(), true))
    }

    @Test fun 暂停时清空和切换方式仍会刷新() {
        val buffer = SerialBuffer()
        val reader = SerialReader(buffer)
        buffer.append(SerialFlow.IN, "ab\n".toByteArray())
        val frame = reader.read(SerialMode.TEXT)
        assertEquals(1, frame.lines.size)
        buffer.clear()
        assertTrue(needsFrame(1, buffer.totals.value, true, frame, true))
        val cleared = reader.read(SerialMode.TEXT)
        assertTrue(cleared.lines.isEmpty())
        // 清空后收到的新数据仍受暂停约束。
        buffer.append(SerialFlow.IN, "cd\n".toByteArray())
        assertFalse(needsFrame(2, buffer.totals.value, true, cleared, true))
        assertTrue(needsFrame(2, buffer.totals.value, true, cleared, false))
    }

    @Test fun 拔出后停留在原记录且重插可找回() {
        val online = serialEntries(listOf(a, b), setOf(b.first), listOf(a.second, b.second))
        assertEquals(2, online.size)
        assertEquals(b.first, pickSerial(online, null)?.key)
        val choice = SerialChoice(a.first, a.second)
        assertEquals(a.first, pickSerial(online, choice)?.key)
        val gone = pickSerial(serialEntries(listOf(b), setOf(b.first), listOf(a.second, b.second)), choice)
        assertEquals(a.second, gone?.label)
        assertFalse(gone!!.online)
        assertEquals("9-0", pickSerial(serialEntries(listOf("9-0" to a.second, b), emptySet(), listOf(a.second)), choice)?.key)
        assertNull(pickSerial(emptyList(), choice))
    }

    @Test fun 同名设备显示完整标识() {
        val twins = serialEntries(listOf(a, "3-0" to "Ch34x · 1a86:55d3 · 1", b), emptySet(), emptyList())
        assertEquals(a.second, twins[0].shortName(twins))
        assertEquals("Cp21xx", twins[2].shortName(twins))
    }
}
