package com.deskone.usb

import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class SerialProtocolTest {
    private val output = ByteArrayOutputStream()
    private val usb = ByteArrayOutputStream()
    private val actions = mutableListOf<Int>()
    private val bridge = SerialProtocol(output, usb::write, { actions.add(it); it }, { actions.add(it); true }, { actions.add(it) })

    @Test fun 二进制固件逐字节读写保留转义值() {
        val payload = ByteArray(16384) { it.toByte() }
        bridge.receive(payload, payload.size)
        val encoded = output.toByteArray()
        assertEquals(payload.size + 64, encoded.size)
        bridge.serve(object : ByteArrayInputStream(encoded) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, 1)
        })
        assertArrayEquals(payload, usb.toByteArray())
    }

    @Test fun 传递波特率复位和清空命令并确认() {
        val input = byteArrayOf(-1,-6,44,1,0,1,-62,0,-1,-16,
            -1,-6,44,5,8,-1,-16, -1,-6,44,5,12,-1,-16, -1,-6,44,12,3,-1,-16)
        bridge.serve(input.inputStream())
        assertEquals(listOf(115200, 8, 12, 3), actions)
        assertEquals(0, usb.size())
        assertArrayEquals(byteArrayOf(-1,-3,0,-1,-5,0, -1,-6,44,101,0,1,-62,0,-1,-16,
            -1,-6,44,105,8,-1,-16, -1,-6,44,105,12,-1,-16, -1,-6,44,112,3,-1,-16), output.toByteArray())
    }

    @Test fun 未完成或过长的子协商不会向设备写入() {
        bridge.serve((byteArrayOf(-1,-6,44,1) + ByteArray(90)).inputStream())
        bridge.serve(byteArrayOf(-1,-6,44,5,8,-1).inputStream())
        assertTrue(actions.isEmpty())
        assertEquals(0, usb.size())
    }
}
