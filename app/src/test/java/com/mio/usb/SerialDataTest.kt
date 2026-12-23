package com.mio.usb

import org.junit.Assert.*
import org.junit.Test

class SerialDataTest {
    private fun SerialBuffer.input(text: String, time: Long = 1) = append(SerialFlow.IN, text.toByteArray(), time)

    @Test fun 原始字节完整保留且可导出() {
        val buffer = SerialBuffer()
        val all = ByteArray(256) { it.toByte() }
        buffer.append(SerialFlow.IN, all); buffer.append(SerialFlow.OUT, byteArrayOf(9)); buffer.event("断开"); buffer.append(SerialFlow.IN, byteArrayOf(0, -1))
        assertArrayEquals(all + byteArrayOf(0, -1), buffer.raw())
        assertEquals(258L, buffer.totals.value.received)
        assertEquals(1L, buffer.totals.value.sent)
    }

    @Test fun 溢出丢弃最旧数据并计数() {
        val buffer = SerialBuffer(1000)
        repeat(100) { buffer.append(SerialFlow.IN, ByteArray(100) { _ -> it.toByte() }) }
        val left = buffer.raw()
        assertEquals(10_000L, left.size + buffer.totals.value.dropped)
        assertEquals(99, left.last().toInt())
        assertTrue(buffer.since(98).single().seq == 99L)
        assertTrue(buffer.since(99).isEmpty())
    }

    @Test fun 跨包的多字节文字不乱码() {
        val text = SerialText()
        val bytes = "温度正常\r\n下一行".toByteArray()
        bytes.forEachIndexed { i, b -> text.add(SerialRecord(i.toLong(), 1, SerialFlow.IN, byteArrayOf(b))) }
        assertEquals(listOf("温度正常", "下一行"), text.lines().map { it.text })
    }

    @Test fun 收发交错时各自成行() {
        val text = SerialText()
        fun add(flow: SerialFlow, value: String) = text.add(SerialRecord(0, 1, flow, value.toByteArray()))
        add(SerialFlow.IN, "ab"); add(SerialFlow.OUT, "AT\n"); add(SerialFlow.IN, "cd\n")
        assertEquals(setOf("abcd", "AT"), text.lines().map { it.text }.toSet())
    }

    @Test fun HEX输入校验() {
        fun hex(text: String) = parseSerialInput(text, true, SerialEnding.NONE)
        assertArrayEquals(byteArrayOf(0, -1, 0x1a), (hex("00 FF,0x1a") as SerialInput.Ready).bytes)
        assertTrue((hex("0 11") as SerialInput.Invalid).reason.contains("奇数位"))
        assertTrue((hex("11 G1") as SerialInput.Invalid).reason.contains("第 4 个"))
        assertArrayEquals("好\r\n".toByteArray(), (parseSerialInput("好", false, SerialEnding.CRLF) as SerialInput.Ready).bytes)
    }

    @Test fun HEX行格式() {
        val row = hexRow(16, byteArrayOf(0, -1, 65), 0, 3)
        assertTrue(row.startsWith("00000010  00 FF 41 "))
        assertTrue(row.endsWith("..A"))
    }

    @Test fun 解析数值() {
        assertEquals(mapOf("通道 1" to 23.5), parseSample("23.5"))
        assertEquals(listOf(1.0, -2.0, 3e3), parseSample("1, -2, 3e3")!!.values.toList())
        assertEquals(mapOf("温度" to 23.5, "湿度" to 60.0), parseSample("温度:23.5,湿度:60"))
        assertEquals(mapOf("temp" to 23.5), parseSample("temp = 23.5℃"))
        assertNull(parseSample("ready")); assertNull(parseSample("1,abc")); assertNull(parseSample("NaN"))
    }

    @Test fun 降采样保留尖峰且断线分段() {
        val rows = List(10_000) { PlotSample(it.toLong(), mapOf("a" to if (it == 4321) 99.0 else 1.0)) }
        val run = plotRuns(rows, "a", 0, 9_999, 100).single()
        assertTrue(run.size <= 100)
        assertEquals(99.0, run.maxOf { it.max }, 0.0)
        val split = rows.take(10) + PlotSample(10, null) + rows.drop(11).take(10)
        assertEquals(2, plotRuns(split, "a", 0, 30, 100).size)
    }

    @Test fun 读取器清空后重新开始且导出一致() {
        val buffer = SerialBuffer(); val reader = SerialReader(buffer)
        buffer.input("a:1\n", 1); buffer.input("坏行\n", 2); buffer.event("断开"); buffer.input("a:2\n", 3)
        val frame = reader.read(SerialMode.PLOT)
        assertEquals(1L, frame.invalid)
        assertEquals("时间戳(ms),a\n1,1.0\n3,2.0\n", plotCsv(frame.samples, frame.channels))
        buffer.clear(); buffer.input("b", 9)
        assertEquals(listOf("b"), reader.read(SerialMode.TEXT).lines.map { it.text })
    }

    @Test fun 字节尾部偏移连续() {
        val tail = ByteTail(32)
        repeat(10) { tail.add(ByteArray(7)) }
        assertEquals(70L, tail.end); assertEquals(0L, tail.start % 16); assertTrue(tail.bytes.size <= 32)
    }
}
