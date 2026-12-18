package com.deskone.dsh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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

class AgentChannelTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun client(scope: CoroutineScope): DshClient {
        val connection = DshConnection(server.url("/").toString(), initialCookie = DshCookie("dsh-auth-t", "v1", "placeholder"))
        val rpc = DshRpc(connection)
        val carrier = NoopCarrier()
        return DshClient(connection, rpc, carrier, DshMux(carrier, MuxOptions(autoReconnect = false), scope))
    }

    private fun upgrade(handler: (WebSocket, JSONObject) -> Unit) {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"op":"ready","v":1}""")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                handler(webSocket, message)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
    }

    private fun reply(ws: WebSocket, id: Int, result: JSONObject) {
        ws.send(JSONObject().put("id", id).put("ok", true).put("result", result).toString())
    }

    private fun fail(ws: WebSocket, id: Int, code: String, message: String) {
        ws.send(JSONObject().put("id", id).put("ok", false)
            .put("error", JSONObject().put("code", code).put("message", message)).toString())
    }

    @Test fun requestGetsOneReplyArrayFramesAreIgnoredAndPushesArrive() = runBlocking {
        upgrade { ws, message ->
            when (message.getString("op")) {
                "list" -> {
                    // 数组帧是节点之间的蜂巢消息，必须被忽略
                    ws.send("[1,2,3]")
                    ws.send(JSONObject().put("op", "events").put("key", "claude/s1").put("instanceId", "i1")
                        .put("activeTurn", JSONObject().put("turnToken", 4))
                        .put("events", JSONArray().put(JSONObject().put("type", "turn.start").put("turn", 1)))
                        .toString())
                    reply(ws, message.getInt("id"), JSONObject()
                        .put("backends", JSONArray().put(JSONObject().put("id", "claude").put("label", "Claude Code")
                            .put("kind", "native").put("installed", true).put("auth", "ok").put("version", "1.0.0")))
                        .put("live", JSONArray()))
                }
            }
        }
        val scope = this
        val channel = AgentChannel(client(scope), scope)
        val pushes = CopyOnWriteArrayList<AgentChannelPush>()
        val collector = launch { channel.pushes.collect { pushes += it } }
        val snapshot = channel.list()
        assertEquals("claude", snapshot.backends.single().id)
        assertTrue(snapshot.backends.single().installed)
        assertTrue(snapshot.backends.single().authOk)
        withTimeout(2_000) { while (pushes.isEmpty()) delay(10) }
        val events = pushes.filterIsInstance<AgentChannelPush.Events>().single()
        assertEquals("claude/s1", events.key)
        assertEquals("i1", events.turn?.instanceId)
        assertEquals(4L, events.turn?.turnToken)
        assertEquals(1, events.events.size)
        collector.cancel()
        channel.dispose()
    }

    @Test fun failedReplyBecomesRemoteExceptionWithCode() = runBlocking {
        upgrade { ws, message -> fail(ws, message.getInt("id"), "bad-request", "target.kind must be create or resume") }
        val channel = AgentChannel(client(this), this)
        val error = runCatching { channel.create("claude", null) }.exceptionOrNull()
        assertTrue(error is DshRemoteException)
        assertEquals("agent-backends/bad-request", (error as DshRemoteException).code)
        assertEquals("target.kind must be create or resume", error.message)
        channel.dispose()
    }

    @Test fun socketDropFailsPendingRequestAndNotifiesDown() = runBlocking {
        upgrade { ws, _ -> ws.close(1000, "bye") }
        val scope = this
        val channel = AgentChannel(client(scope), scope)
        val pushes = CopyOnWriteArrayList<AgentChannelPush>()
        val collector = launch { channel.pushes.collect { pushes += it } }
        val error = runCatching { channel.attach("claude/s1") }.exceptionOrNull()
        assertTrue(error is DshTransportException)
        withTimeout(2_000) { while (pushes.none { it is AgentChannelPush.Down }) delay(10) }
        collector.cancel()
        channel.dispose()
    }

    @Test fun cancelNamesObservedTurnAndUnknownOrFailedThrow() = runBlocking {
        val sent = CopyOnWriteArrayList<JSONObject>()
        upgrade { ws, message ->
            sent += message
            when (message.getString("op")) {
                "cancel" -> when (message.getString("key")) {
                    "codex/s1" -> reply(ws, message.getInt("id"), JSONObject().put("outcome", "confirmed"))
                    "codex/s2" -> reply(ws, message.getInt("id"), JSONObject().put("outcome", "skipped"))
                    "codex/s3" -> reply(ws, message.getInt("id"), JSONObject().put("outcome", "unknown")
                        .put("error", JSONObject().put("code", "cancel-result-unknown").put("message", "no receipt")))
                    else -> reply(ws, message.getInt("id"), JSONObject().put("outcome", "failed"))
                }
            }
        }
        val channel = AgentChannel(client(this), this)
        val turn = AgentTurnTarget("instance-a", 7)
        channel.cancel("codex/s1", turn)
        channel.cancel("codex/s2", turn)
        val target = sent.first().getJSONObject("target")
        assertEquals("instance-a", target.getString("instanceId"))
        assertEquals(7L, target.getLong("turnToken"))
        val unknown = runCatching { channel.cancel("codex/s3", turn) }.exceptionOrNull()
        assertTrue(unknown is DshRemoteException)
        assertEquals("agent-backends/cancel-result-unknown", (unknown as DshRemoteException).code)
        assertEquals("no receipt", unknown.message)
        val failed = runCatching { channel.cancel("codex/s4", turn) }.exceptionOrNull()
        assertEquals("agent-backends/cancel-failed", (failed as DshRemoteException).code)
        channel.dispose()
    }

    @Test fun submitSendsUserTextAsIsWithClientMessageId() = runBlocking {
        val sent = CopyOnWriteArrayList<JSONObject>()
        upgrade { ws, message ->
            sent += message
            reply(ws, message.getInt("id"), JSONObject().put("accepted", true))
        }
        val channel = AgentChannel(client(this), this)
        val raw = "  原样发送，不加前缀  "
        val receipt = channel.submit("claude/s1", raw, "msg-1")
        assertTrue(receipt.accepted)
        val submit = sent.single()
        assertEquals("submit", submit.getString("op"))
        assertEquals("claude/s1", submit.getString("key"))
        assertEquals("turn", submit.getString("placement"))
        val input = submit.getJSONObject("input")
        assertEquals(raw, input.getString("text"))
        assertEquals("msg-1", input.getString("clientMessageId"))
        assertFalse(input.has("images"))
        assertFalse(submit.toString().contains("DeskOne"))
        channel.dispose()
    }

    @Test fun permissionAndQuestionPayloadsMatchBridgeContract() = runBlocking {
        val sent = CopyOnWriteArrayList<JSONObject>()
        upgrade { ws, message ->
            sent += message
            reply(ws, message.getInt("id"), JSONObject())
        }
        val channel = AgentChannel(client(this), this)
        channel.permission("claude/s1", "p1", "allow-once")
        channel.permission("claude/s1", "p2", "reject", message = "不要动这个文件")
        channel.permission("claude/s1", "p3", "allow-always", optionId = "always")
        assertEquals("allow-once", sent[0].getJSONObject("decision").getString("kind"))
        assertEquals("reject", sent[1].getJSONObject("decision").getString("kind"))
        assertEquals("不要动这个文件", sent[1].getJSONObject("decision").getString("message"))
        assertEquals("always", sent[2].getJSONObject("decision").getString("optionId"))
        channel.question("claude/s1", "q1", listOf(AgentQuestionAnswer(listOf("Yes"), "补充")))
        val answers = sent[3].getJSONObject("answers").getJSONArray("answers").getJSONObject(0)
        assertEquals("Yes", answers.getJSONArray("selected").getString(0))
        assertEquals("补充", answers.getString("custom"))
        channel.question("claude/s1", "q2", null)
        assertTrue(sent[4].isNull("answers"))
        assertTrue(sent[3].getString("op") == "question")
        channel.dispose()
    }

    @Test fun httpSnapshotSessionsAndImageUseSameCookieAndHost() = runBlocking {
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                return when {
                    request.path!!.startsWith("/dsh-go/v1/agent-backends/sessions") ->
                        MockResponse().setBody(JSONObject().put("v", 1).put("sessions", JSONArray()
                            .put(JSONObject().put("id", "s1").put("title", "修 bug").put("cwd", "/root/workspace").put("updatedAt", 5L))).toString())
                    request.path!!.startsWith("/dsh-go/v1/agent-backends/image") ->
                        MockResponse().setBody("PNGDATA")
                    request.path!!.startsWith("/dsh-go/v1/agent-backends") ->
                        MockResponse().setBody(JSONObject().put("v", 1).put("backends", JSONArray()
                            .put(JSONObject().put("id", "codex").put("label", "Codex").put("installed", false))).put("live", JSONArray()).toString())
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val api = AgentBackendsApi(client(this))
        val snapshot = api.snapshot(refresh = true)
        assertFalse(snapshot.backends.single().installed)
        val first = seen.first()
        assertEquals("zh", first.requestUrl!!.queryParameter("lang"))
        assertEquals("1", first.requestUrl!!.queryParameter("refresh"))
        assertEquals("dsh-auth-t=v1", first.getHeader("Cookie"))
        assertNull(first.getHeader("Origin"))
        assertTrue(first.path!!.startsWith("/dsh-go/v1/agent-backends?"))
        val sessions = api.sessions("codex", cwd = "/root/workspace")
        assertEquals("修 bug", sessions.single().title)
        assertEquals("codex", seen.last().requestUrl!!.queryParameter("backend"))
        assertEquals("/root/workspace", seen.last().requestUrl!!.queryParameter("cwd"))
        val image = api.image("claude/s1", "img1")
        assertEquals("PNGDATA", String(image))
    }

    @Test fun http404WithoutErrorMeansHostHasNoAgentBackends() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404)
        }
        val api = AgentBackendsApi(client(this))
        val error = runCatching { api.snapshot() }.exceptionOrNull()
        assertTrue(error is DshRemoteException)
        assertEquals("agent-backends/unsupported", (error as DshRemoteException).code)
    }

    private class NoopCarrier : DshCarrier {
        override val kind = "noop"
        override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult = RpcResult.Ok(null)
        override suspend fun openLink(options: MuxOptions): DshMuxLink = throw DshTransportException("not used")
        override suspend fun close() = Unit
    }
}
