package com.deskone.data.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalScrollbackTest {
    @Test
    fun splitsLinesAndNormalizesCarriageReturns() {
        val buffer = TerminalScrollback(maxLines = 10)
        buffer.append("first\r\nsecond\n\nthird".toByteArray())
        assertEquals("first\nsecond\n\nthird", buffer.snapshot())
        assertEquals(3, buffer.completedLineCount())
        assertEquals(4, buffer.lineCount())
    }

    @Test
    fun partialUtf8CharactersAreNotCorruptedAcrossChunks() {
        val text = "你好，终端 🌈 结束\n第二行\n"
        val bytes = text.toByteArray(Charsets.UTF_8)
        // 在每个可能的字节边界切块，覆盖 2/3/4 字节字符被拆开的情况。
        for (cut in 1 until bytes.size) {
            val buffer = TerminalScrollback(maxLines = 10)
            buffer.append(bytes, 0, cut)
            buffer.append(bytes, cut, bytes.size - cut)
            assertEquals("cut=$cut", "你好，终端 🌈 结束\n第二行", buffer.snapshot())
        }
    }

    @Test
    fun byteByByteFeedProducesSameText() {
        val bytes = "red绿blue蓝\n".toByteArray(Charsets.UTF_8)
        val buffer = TerminalScrollback(maxLines = 10)
        for (b in bytes) buffer.append(byteArrayOf(b))
        assertEquals("red绿blue蓝", buffer.snapshot())
    }

    @Test
    fun invalidUtf8IsReplacedInsteadOfDroppedOrLooping() {
        val buffer = TerminalScrollback(maxLines = 10)
        buffer.append(byteArrayOf(0x61, 0xFF.toByte(), 0x62, 0x0A))
        assertEquals("a\uFFFDb", buffer.snapshot())
    }

    @Test
    fun oldestLinesAreEvictedAtCapacity() {
        val buffer = TerminalScrollback(maxLines = 3)
        buffer.append("1\n2\n3\n4\n5\n".toByteArray())
        assertEquals("3\n4\n5", buffer.snapshot())
        assertEquals(3, buffer.completedLineCount())
        assertEquals(3, buffer.lineCount())
    }

    @Test
    fun defaultCapacityIsTenThousandLines() {
        assertEquals(10_000, TerminalConfig.SCROLLBACK_LINES)
        val buffer = TerminalScrollback()
        val text = buildString { for (i in 0 until 10_005) append("l").append(i).append('\n') }
        buffer.append(text.toByteArray())
        val lines = buffer.snapshot().split('\n')
        assertEquals(10_000, lines.size)
        assertEquals("l5", lines.first())
        assertEquals("l10004", lines.last())
        assertEquals(10_000, buffer.lineCount())
    }

    @Test
    fun singleLineIsCappedToBoundMemory() {
        val buffer = TerminalScrollback(maxLines = 10, maxLineChars = 4)
        buffer.append("abcdefgh\n".toByteArray())
        assertEquals("abcd\nefgh", buffer.snapshot())
    }

    @Test
    fun clearResetsAllState() {
        val buffer = TerminalScrollback(maxLines = 5)
        buffer.append("a\nb".toByteArray())
        buffer.clear()
        assertEquals("", buffer.snapshot())
        assertEquals(0, buffer.lineCount())
        buffer.append("新\n".toByteArray())
        assertEquals("新", buffer.snapshot())
    }

    @Test
    fun trailingIncompleteUtf8IsHeldUntilNextChunk() {
        val bytes = "终".toByteArray(Charsets.UTF_8) // 3 字节
        val buffer = TerminalScrollback(maxLines = 5)
        buffer.append(bytes, 0, 2)
        assertEquals("", buffer.snapshot())
        buffer.append(bytes, 2, 1)
        assertEquals("终", buffer.snapshot())
    }
}
