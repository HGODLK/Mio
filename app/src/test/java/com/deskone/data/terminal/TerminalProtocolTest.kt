package com.deskone.data.terminal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalProtocolTest {
    @Test
    fun inputFrameUsesBigEndianLengthAndKeepsRawBytes() {
        val payload = byteArrayOf(0x03, 0x04, 0x1a, 0x0c, 0x12, 0x09, 0x1b, '['.code.toByte(), 'A'.code.toByte())
        val frame = TerminalProtocol.encodeInput(payload, 0, payload.size)
        assertEquals(TerminalProtocol.TYPE_INPUT + payload.size + 4, frame.size)
        assertEquals(TerminalProtocol.TYPE_INPUT.toByte(), frame[0])
        assertEquals(0, frame[1].toInt() and 0xFF)
        assertEquals(0, frame[2].toInt() and 0xFF)
        assertEquals(0, frame[3].toInt() and 0xFF)
        assertEquals(payload.size, frame[4].toInt() and 0xFF)
        assertArrayEquals(payload, frame.copyOfRange(5, frame.size))

        val (decoded, next) = TerminalProtocol.decodeInput(frame)!!
        assertArrayEquals(payload, decoded)
        assertEquals(frame.size, next)
    }

    @Test
    fun inputFrameEncodesUtf8ChineseAndSupportsSlice() {
        val text = "中文输入"
        val bytes = text.toByteArray(Charsets.UTF_8)
        val padded = ByteArray(bytes.size + 3).also { System.arraycopy(bytes, 0, it, 2, bytes.size) }
        val frame = TerminalProtocol.encodeInput(padded, 2, bytes.size)
        val length = ((frame[1].toInt() and 0xFF) shl 24) or ((frame[2].toInt() and 0xFF) shl 16) or
            ((frame[3].toInt() and 0xFF) shl 8) or (frame[4].toInt() and 0xFF)
        assertEquals(bytes.size, length)
        assertArrayEquals(bytes, frame.copyOfRange(5, frame.size))
    }

    @Test
    fun framesCanBeConcatenatedAndDecodedSequentially() {
        val all = TerminalProtocol.encodeInput("ls\r".toByteArray()) +
            TerminalProtocol.encodeInput(byteArrayOf(0x03)) +
            TerminalProtocol.encodeResize(40, 120) +
            TerminalProtocol.encodeInput("top\r".toByteArray())
        val (first, p1) = TerminalProtocol.decodeInput(all, 0)!!
        assertEquals("ls\r", first.toString(Charsets.UTF_8))
        val (second, p2) = TerminalProtocol.decodeInput(all, p1)!!
        assertArrayEquals(byteArrayOf(0x03), second)
        val resize = TerminalProtocol.decodeResize(all.copyOfRange(p2, p2 + TerminalProtocol.RESIZE_FRAME_BYTES))
        assertEquals(40 to 120, resize)
        val (third, p4) = TerminalProtocol.decodeInput(all, p2 + TerminalProtocol.RESIZE_FRAME_BYTES)!!
        assertEquals("top\r", third.toString(Charsets.UTF_8))
        assertEquals(all.size, p4)
    }

    @Test
    fun resizeFrameIsFiveBytesBigEndianAndClamped() {
        val frame = TerminalProtocol.encodeResize(37, 150)
        assertEquals(TerminalProtocol.RESIZE_FRAME_BYTES, frame.size)
        assertEquals(TerminalProtocol.TYPE_RESIZE.toByte(), frame[0])
        assertEquals(0, frame[1].toInt() and 0xFF)
        assertEquals(37, frame[2].toInt() and 0xFF)
        assertEquals(0, frame[3].toInt() and 0xFF)
        assertEquals(150, frame[4].toInt() and 0xFF)
        assertEquals(37 to 150, TerminalProtocol.decodeResize(frame))

        val huge = TerminalProtocol.encodeResize(9999, 99999)
        assertEquals(TerminalConfig.MAX_ROWS to TerminalConfig.MAX_COLS, TerminalProtocol.decodeResize(huge))
        val tiny = TerminalProtocol.encodeResize(1, 1)
        assertEquals(TerminalConfig.MIN_ROWS to TerminalConfig.MIN_COLS, TerminalProtocol.decodeResize(tiny))
        // u16 高字节：300 行必须以大端写入
        val big = TerminalProtocol.encodeResize(300, 700)
        assertEquals(300, ((big[1].toInt() and 0xFF) shl 8) or (big[2].toInt() and 0xFF))
        assertEquals(300 to 700, TerminalProtocol.decodeResize(big))
    }

    @Test
    fun oversizedInputIsRejected() {
        val bytes = ByteArray(TerminalProtocol.MAX_INPUT_FRAME_BYTES + 1)
        val error = runCatching { TerminalProtocol.encodeInput(bytes, 0, bytes.size) }.exceptionOrNull()
        assertEquals(true, error is IllegalArgumentException)
        val badRange = runCatching { TerminalProtocol.encodeInput(byteArrayOf(1, 2), 1, 2) }.exceptionOrNull()
        assertEquals(true, badRange is IllegalArgumentException)
    }

    @Test
    fun decoderRejectsMalformedFrames() {
        assertNull(TerminalProtocol.decodeResize(byteArrayOf(1, 0, 0, 0, 0)))
        assertNull(TerminalProtocol.decodeInput(byteArrayOf(2, 0, 0, 0, 0)))
        // 长度声明 5 字节但实际不足
        assertNull(TerminalProtocol.decodeInput(byteArrayOf(1, 0, 0, 0, 5, 1, 2)))
    }
}
