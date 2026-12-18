package com.deskone.dsh

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class DshConnectionTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() {
        server.shutdown()
    }

    @Test fun loginStoresMintedCookieAndSendsOnlyHost() = runBlocking {
        server.enqueue(MockResponse()
            .setResponseCode(303)
            .addHeader("Location", "./")
            .addHeader("Set-Cookie", "dsh-auth-test=v1.abc123; Max-Age=3600; Path=/; HttpOnly; SameSite=Strict"))
        val connection = DshConnection(server.url("/").toString())
        val cookie = connection.login("launch-token")
        assertEquals("dsh-auth-test", cookie.name)
        assertEquals("v1.abc123", cookie.value)
        assertEquals(connection.authority, cookie.authority)
        assertTrue(cookie.expiresAt!! > System.currentTimeMillis())
        val request = server.takeRequest()
        assertEquals("/?token=launch-token", request.path)
        assertEquals(connection.authority, request.getHeader("Host"))
        assertNull(request.getHeader("Origin"))
        assertNull(request.getHeader("sec-fetch-site"))
    }

    @Test fun rpcSendsEnvelopeCookieHostAndNeverOrigin() = runBlocking {
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val body = JSONObject(request.body.clone().readUtf8())
                val rpcId = body.getString("rpcId")
                return jsonResponse(JSONObject().put("type", "server-response").put("rpcId", rpcId)
                    .put("result", JSONObject().put("ok", true).put("value", JSONObject().put("items", org.json.JSONArray()))))
            }
        }
        val connection = DshConnection(server.url("/").toString(), initialCookie = DshCookie("dsh-auth-x", "v1", "placeholder"))
        val rpc = DshRpc(connection)
        val value = rpc.call("session/list", JSONObject().put("_request", JSONObject())) as JSONObject
        assertTrue(value.has("items"))
        val request = seen.single()
        assertEquals("/api/session/list", request.path)
        assertEquals(connection.authority, request.getHeader("Host"))
        assertEquals("dsh-auth-x=v1", request.getHeader("Cookie"))
        assertNull(request.getHeader("Origin"))
        val body = JSONObject(request.body.clone().readUtf8())
        assertEquals("client-request", body.getString("type"))
        assertEquals("session/list", body.getString("method"))
        assertEquals("_request", body.getJSONObject("payload").getJSONObject("args").keys().next())
    }

    @Test fun oneUnauthorizedResponseRelogsWithCurrentTokenAndRetries() = runBlocking {
        val postCookies = CopyOnWriteArrayList<String?>()
        val loginCount = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/?token=fresh-token") {
                    loginCount.incrementAndGet()
                    return MockResponse().setResponseCode(303)
                        .addHeader("Set-Cookie", "dsh-auth-new=v1.new; Max-Age=3600; Path=/")
                        .addHeader("Location", "./")
                }
                postCookies += request.getHeader("Cookie")
                if (request.getHeader("Cookie") != "dsh-auth-new=v1.new") {
                    return MockResponse().setResponseCode(401)
                }
                val body = JSONObject(request.body.readUtf8())
                return jsonResponse(JSONObject().put("type", "server-response").put("rpcId", body.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", JSONObject())))
            }
        }
        val store = MemoryCookieStore(DshCookie("dsh-auth-old", "v1.old", "placeholder"))
        val connection = DshConnection(server.url("/").toString(), cookieStore = store, launchToken = "fresh-token")
        val rpc = DshRpc(connection)
        rpc.call("session/list", JSONObject())
        assertEquals(1, loginCount.get())
        assertEquals(listOf("dsh-auth-old=v1.001", "dsh-auth-new=v1.new").map { it.substringBeforeLast(".") }.size, 2)
        assertEquals(2, postCookies.size)
        assertEquals("dsh-auth-new=v1.new", store.saved?.header)
        assertEquals("dsh-auth-new=v1.new", connection.cookie?.header)
    }

    @Test fun businessErrorAndRpcMismatchAreMappedPerContract() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                val endpoint = body.getString("method")
                return if (endpoint == "session/create") {
                    jsonResponse(JSONObject().put("type", "server-response").put("rpcId", "invalid-request")
                        .put("result", JSONObject().put("ok", false)
                            .put("error", JSONObject().put("code", "gateway/arguments-invalid").put("message", "bad args"))))
                } else {
                    jsonResponse(JSONObject().put("type", "server-response").put("rpcId", "different")
                        .put("result", JSONObject().put("ok", true).put("value", JSONObject())))
                }
            }
        }
        val connection = DshConnection(server.url("/").toString(), initialCookie = DshCookie("dsh-auth-x", "v1", "placeholder"))
        val rpc = DshRpc(connection)
        val remote = assertThrows(DshRemoteException::class.java) {
            runBlocking { rpc.call("session/create", JSONObject()) }
        }
        assertEquals("gateway/arguments-invalid", remote.code)
        assertEquals("bad args", remote.message)
        assertTrue(remote.isGatewayError)
        assertThrows(DshProtocolException::class.java) {
            runBlocking { rpc.call("session/list", JSONObject()) }
        }
        Unit
    }

    @Test fun httpRefusalsAndEndpointValidation() {
        val connection = DshConnection(server.url("/").toString(), initialCookie = DshCookie("dsh-auth-x", "v1", "placeholder"))
        server.enqueue(MockResponse().setResponseCode(403))
        val error = assertThrows(DshHttpException::class.java) {
            runBlocking { DshRpc(connection).call("session/list", JSONObject()) }
        }
        assertEquals(403, error.statusCode)
        assertTrue(error.message!!.contains("Host/Origin trust fence"))
        listOf("../x", "", "a//b", "a/\u0000").forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { DshRpc.checkRemoteEndpoint(bad) }
        }
        DshRpc.checkRemoteEndpoint("\$events/result")
    }

    private fun jsonResponse(json: JSONObject) = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(json.toString())

    private class MemoryCookieStore(private var current: DshCookie?) : DshCookieStore {
        var saved: DshCookie? = current
        override fun load(): DshCookie? = current
        override fun save(cookie: DshCookie) { saved = cookie; current = cookie }
        override fun clear() { saved = null; current = null }
    }
}
