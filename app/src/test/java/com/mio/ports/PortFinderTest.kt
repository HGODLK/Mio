package com.mio.ports

import org.junit.Assert.*
import org.junit.Test

class PortFinderTest {
    @Test fun 识别常见开发服务输出并去重() {
        val vite = "\u001B[32m  ➜  Local:   http://localhost:\u001B[1m5173\u001B[22m/\n  ➜  Network: http://192.168.1.8:5173/"
        val item = findEndpoints(vite).single()
        assertEquals("http://127.0.0.1:5173", item.url)
        assertEquals("http://127.0.0.1:8000", findEndpoints("Serving HTTP on 0.0.0.0 port 8000 (http://0.0.0.0:8000/) ...").single().also { assertTrue(it.wildcard) }.url)
        assertEquals(3000, findEndpoints("Server listening on port 3000").single().port)
        assertNull(findEndpoints("redis at 127.0.0.1:6379").single().scheme)
    }

    @Test fun 局域网地址与凭据不会被收集() {
        assertTrue(findEndpoints("http://192.168.1.8:5173/ http://example.com:80/").isEmpty())
        val item = findEndpoints("http://user:pw@127.0.0.1:8888/lab?token=abcdef").single()
        assertEquals("http://127.0.0.1:8888/lab", item.url)
    }

    @Test fun 端口冲突单独识别() {
        val text = "Error: listen EADDRINUSE: address already in use :::3000"
        assertEquals(setOf(3000), findConflicts(text))
        assertTrue(findEndpoints(text).isEmpty())
        assertEquals(setOf(8080), findConflicts("Port 8080 is already in use"))
    }

    @Test fun 手动添加只接受本机() {
        assertEquals("http://127.0.0.1:5173", parseManual("5173")?.url)
        assertEquals("https://127.0.0.1:8443/a", parseManual("https://localhost:8443/a")?.url)
        assertNull(parseManual("70000")); assertNull(parseManual("http://192.168.0.1:80")); assertNull(parseManual("abc"))
    }

    @Test fun 解析监听表() {
        val head = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
        val v4 = head + "   0: 0100007F:1435 00000000:0000 0A 00000000:00000000 00:00000000 00000000 10100        0 4242 1\n   1: 0100007F:1436 0100007F:1435 01 00000000:00000000 00:00000000 00000000 10100        0 4243 1"
        assertEquals(listOf(Listening("127.0.0.1", 5173, 4242)), parseListening(v4))
        val v6 = head + "   0: 00000000000000000000000000000000:0BB8 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000 10100        0 7 1"
        assertEquals(listOf(Listening("::", 3000, 7)), parseListening(v6))
    }
}
