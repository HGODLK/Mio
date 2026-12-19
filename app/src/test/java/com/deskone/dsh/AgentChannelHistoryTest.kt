package com.deskone.dsh

import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** AgentChannel.attach 的分页参数透传与游标解析；旧主机缺字段时保持整份历史的旧语义。 */
class AgentChannelHistoryTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun client(): DshClient = DshClient(DshConnection(server.url("/").toString(), token = "test-token"))

    private fun reply(ws: WebSocket, id: Int, result: JSONObject) {
        ws.send(JSONObject().put("id", id).put("ok", true).put("result", result).toString())
    }

    private fun attachResult(vararg extra: Pair<String, Any?>): JSONObject = JSONObject()
        .put("key", "claude/s1").put("backendId", "claude").put("sessionId", "s1")
        .put("events", JSONArray().put(JSONObject().put("type", "turn.start").put("turn", 1)))
        .apply { for ((name, value) in extra) put(name, value) }

    @Test fun attach发送limit与before并解析游标与旧主机兼容() = runBlocking {
        val sent = CopyOnWriteArrayList<JSONObject>()
        var call = 0
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"op":"ready","v":1}""")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                if (message.getString("op") != "attach") return
                sent += message
                val result = when (call++) {
                    // 最新一页：带 hasMore 与游标。
                    0 -> attachResult("hasMore" to true, "nextCursor" to 42L)
                    // 更早一页：到顶，没有更多。
                    1 -> attachResult("hasMore" to false, "nextCursor" to JSONObject.NULL)
                    // 旧主机：不返回分页字段，只回整份日志。
                    else -> attachResult()
                }
                reply(webSocket, message.getInt("id"), result)
            }
        }))
        val channel = AgentChannel(client(), this)

        val newest = channel.attach("claude/s1", limit = 12)
        assertEquals(12, sent[0].getInt("limit"))
        assertFalse(sent[0].has("before"))
        assertEquals("claude/s1", sent[0].getString("key"))
        assertEquals(1, newest.events.size)
        assertTrue(newest.hasMore)
        assertEquals(42L, newest.nextCursor)
        assertEquals("claude", newest.session.backendId)

        val oldest = channel.attach("claude/s1", limit = 12, before = 42L)
        assertEquals(12, sent[1].getInt("limit"))
        assertEquals(42L, sent[1].getLong("before"))
        assertFalse(oldest.hasMore)
        assertNull(oldest.nextCursor)

        // 无分页参数的旧式调用：请求里不出现 limit/before，返回整份日志且没有分页状态。
        val full = channel.attach("claude/s1")
        assertEquals("attach", sent[2].getString("op"))
        assertEquals("claude/s1", sent[2].getString("key"))
        assertFalse(sent[2].has("limit"))
        assertFalse(sent[2].has("before"))
        assertFalse(full.hasMore)
        assertNull(full.nextCursor)
        assertEquals(1, full.events.size)
        assertEquals(newest.toAttachment().events, newest.events)
        channel.dispose()
    }

    @Test fun 旧主机或异常分页字段不会产生虚假的更多历史() = runBlocking {
        val replies = listOf(
            attachResult("hasMore" to true, "nextCursor" to JSONObject.NULL),
            attachResult("hasMore" to true),
            attachResult("hasMore" to false, "nextCursor" to 99L),
            attachResult("hasMore" to "yes", "nextCursor" to "abc"),
        )
        var replyIndex = 0
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"op":"ready","v":1}""")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                val result = replies[replyIndex++]
                reply(webSocket, message.getInt("id"), result)
            }
        }))
        val channel = AgentChannel(client(), this)
        repeat(4) {
            val page = channel.attach("claude/s1", limit = 5)
            assertFalse("没有合法游标就不能声称还有更多历史", page.hasMore)
            assertNull(page.nextCursor)
            assertEquals(1, page.events.size)
        }
        channel.dispose()
    }
}
