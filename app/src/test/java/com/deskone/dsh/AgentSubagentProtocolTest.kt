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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** 子代理通道操作（subagent-stop / subagent-history）的参数透传与能力字段解析。 */
class AgentSubagentProtocolTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun client(): DshClient = DshClient(DshConnection(server.url("/").toString(), token = "test-token"))

    @Test fun subagentStop与History使用既有通道操作并解析真实字段() = runBlocking {
        val sent = CopyOnWriteArrayList<JSONObject>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"op":"ready","v":1}""")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                sent += message
                val result = when (message.getString("op")) {
                    "subagent-stop" -> JSONObject().put("stopped", message.getString("agentId") == "a1")
                    "subagent-history" -> JSONObject()
                        .put("events", JSONArray().put(JSONObject().put("type", "assistant.message").put("parentCallId", "a1")))
                        .put("parentAgentId", "parent-1")
                        .put("uuids", JSONArray().put("u1"))
                        .put("hasOlder", true)
                        .put("skippedFromStart", 40)
                        .put("sourceCursor", "cur-9")
                    else -> JSONObject()
                }
                webSocket.send(JSONObject().put("id", message.getInt("id")).put("ok", true).put("result", result).toString())
            }
        }))
        val channel = AgentChannel(client(), this)
        val key = "claude/s1"

        assertTrue(channel.subagentStop(key, "a1"))
        assertEquals("subagent-stop", sent[0].getString("op"))
        assertEquals(key, sent[0].getString("key"))
        assertEquals("a1", sent[0].getString("agentId"))
        assertFalse(channel.subagentStop(key, "gone"))
        assertEquals("subagent-stop", sent[1].getString("op"))
        assertEquals("gone", sent[1].getString("agentId"))

        val page = channel.subagentHistory(key, "a1", AgentSubagentWindow(count = 200, skipFromStart = 40, sourceCursor = "cur-1"))
        assertEquals("subagent-history", sent[2].getString("op"))
        assertEquals(key, sent[2].getString("key"))
        assertEquals("a1", sent[2].getString("agentId"))
        val window = sent[2].getJSONObject("window")
        assertEquals(200, window.getInt("count"))
        assertEquals(40, window.getInt("skipFromStart"))
        assertEquals("cur-1", window.getString("sourceCursor"))
        assertEquals(1, page.events.size)
        assertEquals("a1", page.events.single().getString("parentCallId"))
        assertEquals("parent-1", page.parentAgentId)
        assertEquals(listOf("u1"), page.uuids)
        assertTrue(page.hasOlder)
        assertEquals(40, page.skippedFromStart)
        assertEquals("cur-9", page.sourceCursor)

        // 不带 window 时请求体不携带 window（取最新一页）。
        val latest = channel.subagentHistory(key, "a1")
        assertEquals("subagent-history", sent[3].getString("op"))
        assertFalse(sent[3].has("window"))
        assertEquals("a1", latest.events.single().getString("parentCallId"))
        channel.dispose()
    }

    @Test fun capabilities解析子代理能力标志且旧主机按不支持处理() {
        val caps = AgentSessionCapabilities.fromJson(JSONObject().put("subagents", true).put("subagentHistory", true))
        assertTrue(caps.subagents)
        assertTrue(caps.subagentHistory)
        // 旧主机缺少字段时按 false 处理，不误显示停止/历史入口。
        val legacy = AgentSessionCapabilities.fromJson(JSONObject().put("permissions", true))
        assertFalse(legacy.subagents)
        assertFalse(legacy.subagentHistory)
    }
}