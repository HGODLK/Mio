package com.mio.usb

import org.junit.Assert.*
import org.junit.Test

class DeviceAccessTest {
    @Test fun 复合设备按接口而非厂商识别() {
        assertEquals("ADB",interfaceName(255,66,1))
        assertEquals("Fastboot",interfaceName(255,66,3))
        assertEquals("DFU",interfaceName(254,1,2))
        assertEquals("CDC",interfaceName(10,0,0))
        assertEquals("HID",interfaceName(3,0,0))
        assertEquals("厂商接口",interfaceName(255,0,1))
    }

    @Test fun 模型连接串口的波特率有默认值和范围() {
        assertEquals(115200,serialSpeed(null))
        assertEquals(9600,serialSpeed("9600"))
        listOf("","abc","0","-1","299","4000001").forEach { assertNull(serialSpeed(it)) }
    }

    @Test fun 蓝牙载荷按字节解析并限制长度() {
        assertArrayEquals(byteArrayOf(0,-1,127),hexPayload("00Ff7f"))
        listOf("","0","gg","ff".repeat(513)).forEach { invalid ->
            assertTrue(runCatching { hexPayload(invalid) }.isFailure)
        }
    }

    @Test fun 无线调试拒绝缺失端口及命令参数() {
        listOf("192.168.1.1:12345","[::1]:4321","tablet.local:65535").forEach { assertTrue(validEndpoint(it)) }
        listOf("host:0","host:65536","192.168.1.1","-s:5555","host:1234 shell").forEach { assertFalse(validEndpoint(it)) }
    }
}
