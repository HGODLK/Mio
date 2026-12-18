package com.deskone.dsh

import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class DshConnectionTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun bearerAndHostAreAttachedWithoutOriginOrCookie() {
        val connection = DshConnection(server.url("/").toString(), token = "secret-token")
        val request = connection.authorizedRequest("/dsh-go/v1/agent-backends", mapOf("refresh" to "1"))
        assertEquals("Bearer secret-token", request.header("Authorization"))
        assertEquals(connection.authority, request.header("Host"))
        assertNull(request.header("Origin"))
        assertNull(request.header("Cookie"))
        assertEquals("1", request.url.queryParameter("refresh"))
    }

    @Test fun missingTokenFailsBeforeAnyRequest() {
        val connection = DshConnection(server.url("/").toString())
        val error = runCatching { connection.authorizedRequest("/dsh-go/v1/agent-host?ping=1") }.exceptionOrNull()
        assertTrue(error is DshHttpException)
        assertEquals(401, (error as DshHttpException).statusCode)
    }

    @Test fun httpGetCarriesBearerOnTheWire() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"v":1,"version":"0.1.0"}"""))
        val connection = DshConnection(server.url("/prefix/").toString(), token = "abc_123")
        val response = connection.getText("dsh-go/v1/agent-host", mapOf("ping" to "1"))
        assertEquals(200, response.statusCode)
        val request = server.takeRequest()
        assertEquals("/prefix/dsh-go/v1/agent-host?ping=1", request.path)
        assertEquals("Bearer abc_123", request.getHeader("Authorization"))
        assertNull(request.getHeader("Origin"))
        assertEquals("application/json", request.getHeader("Accept"))
    }

    @Test fun webSocketHandshakeCarriesBearerAndNeverOrigin() = runBlocking {
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                })
            }
        }
        val connection = DshConnection(server.url("/").toString(), token = "ws-token")
        val listener = object : WebSocketListener() {}
        val ws = connection.openWebSocket(AGENT_BACKENDS_CHANNEL_PATH, listener)
        val request = seen.single()
        assertEquals("Bearer ws-token", request.getHeader("Authorization"))
        assertNull(request.getHeader("Origin"))
        assertNull(request.getHeader("Cookie"))
        assertEquals(AGENT_BACKENDS_CHANNEL_PATH, request.path)
        ws.close(1000, null)
        ws.cancel()
        Unit
    }

    @Test fun http401IsReportedAsHttpExceptionByAgentBackendsApi() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(401)
                .setBody("""{"error":{"code":"unauthorized","message":"authentication required"}}""")
        }
        val api = AgentBackendsApi(DshClient(DshConnection(server.url("/").toString(), token = "bad")))
        val error = runCatching { api.snapshot() }.exceptionOrNull()
        assertTrue(error is DshRemoteException)
        assertEquals("agent-backends/unauthorized", (error as DshRemoteException).code)
    }
}
