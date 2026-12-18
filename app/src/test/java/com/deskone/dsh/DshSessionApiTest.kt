package com.deskone.dsh

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DshSessionApiTest {
    @Test fun promptContentContainsOnlyUserTextImagesAndFiles() = runBlocking {
        val rpc = RecordingRpc()
        val api = DshSessionApi(client(rpc), rpc, DshMux(NoopCarrier()))
        val raw = "  请原样发送\n第二行  "
        api.prompt(
            sessionId = "s1",
            text = raw,
            images = listOf(PromptImage("image/png", "AAAA", "a.png")),
            fileReceiptIds = listOf("receipt-1"),
            requestId = "request-fixed",
            mode = "steer",
            timeZone = "Asia/Shanghai",
        )
        val call = rpc.calls.single()
        assertEquals("session/prompt", call.endpoint)
        val request = call.args.getJSONObject("request")
        assertEquals("request-fixed", request.getString("requestId"))
        assertEquals("s1", request.getString("sessionId"))
        assertEquals("steer", request.getString("mode"))
        assertEquals("Asia/Shanghai", request.getString("clientTimeZone"))
        val content = request.getJSONArray("content")
        assertEquals(3, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals(raw, content.getJSONObject(0).getString("text"))
        assertEquals("image", content.getJSONObject(1).getString("type"))
        assertEquals("image/png", content.getJSONObject(1).getString("mediaType"))
        assertEquals("file", content.getJSONObject(2).getString("type"))
        assertEquals("receipt-1", content.getJSONObject(2).getString("receiptId"))
        assertFalse(request.toString().contains("DeskOne"))
    }

    @Test fun sessionLifecycleArgumentsMatchUpstreamNames() = runBlocking {
        val rpc = RecordingRpc().apply {
            handler = { endpoint, _ ->
                when (endpoint) {
                    "session/list" -> JSONObject().put("items", JSONArray()
                        .put(JSONObject().put("sessionId", "s1").put("updatedAt", 1L).put("cwd", "/root/workspace")
                            .put("projections", JSONObject().put("title", "标题"))))
                    "session/create" -> JSONObject().put("sessionId", "s2").put("agentPreset", "default")
                    "session/rename" -> JSONObject().put("title", "新名字")
                    "session/fork" -> JSONObject().put("sessionId", "s3")
                    "workspace/archiveSession" -> JSONObject().put("archivedSessionIds", JSONArray().put("s1"))
                    "workspace/unarchiveSession" -> JSONObject().put("archivedSessionIds", JSONArray())
                    "session/page" -> JSONObject().put("records", JSONArray().put(JSONObject()
                        .put("event", JSONObject().put("seq", 7).put("type", "turn/start").put("data", JSONObject().put("turn", 0)))))
                        .put("hasMore", false)
                    else -> JSONObject()
                }
            }
        }
        val api = DshSessionApi(client(rpc), rpc, DshMux(NoopCarrier()))
        val sessions = api.listSessions()
        assertEquals("s1", sessions.single().sessionId)
        assertEquals("标题", sessions.single().title)
        assertEquals("_request", rpc.calls.last().args.keys().next())

        api.createSession(workspaceId = "w1", cwd = "/root/workspace", sessionId = "s2", agentPreset = "default")
        val create = rpc.calls.last().args.getJSONObject("request")
        assertEquals("w1", create.getString("workspaceId"))
        assertEquals("/root/workspace", create.getString("cwd"))
        assertEquals("s2", create.getString("sessionId"))
        assertEquals("default", create.getString("agentPreset"))

        api.renameSession("s1", "新名字")
        api.forkSession("s1", 12)
        api.archiveSession("s1", stopActivity = true)
        api.unarchiveSession("s1")
        api.updateQueue("s1", "q1", remove = true)
        api.updateQueue("s1", "q1", steer = true)
        api.updateQueue("s1", "q1", editText = "改")
        val page = api.sessionPage("s1", throughSeq = 7, beforeSeq = 3, maxMessages = 50, turnWindow = 2 to 1)
        assertEquals(7, page.events.single().seq)
        val pageRequest = rpc.calls.last().args.getJSONObject("request")
        assertEquals("session", pageRequest.getJSONObject("address").getString("kind"))
        assertEquals("s1", pageRequest.getJSONObject("address").getString("sessionId"))
        assertEquals(7, pageRequest.getInt("throughSeq"))
        assertEquals(3, pageRequest.getInt("beforeSeq"))
        assertEquals(50, pageRequest.getInt("maxMessages"))
        assertEquals(2, pageRequest.getJSONObject("turnWindow").getInt("minMessages"))
        assertEquals(1, pageRequest.getJSONObject("turnWindow").getInt("minTurns"))

        val fork = rpc.calls.first { it.endpoint == "session/fork" }.args.getJSONObject("request")
        assertEquals(12, fork.getInt("atSeq"))
        val archive = rpc.calls.first { it.endpoint == "workspace/archiveSession" }.args.getJSONObject("request")
        assertTrue(archive.getBoolean("stopActivity"))
    }

    @Test fun modelCatalogFallsBackAndCredentialRefsAreValidated() = runBlocking {
        val rpc = RecordingRpc().apply {
            handler = { endpoint, args ->
                when (endpoint) {
                    "models/catalog" -> throw DshRemoteException("gateway/arguments-invalid", "missing route")
                    "session/modelCatalog" -> JSONObject()
                        .put("default", JSONObject().put("provider", "deepseek").put("model", "deepseek-chat"))
                        .put("routableProviders", JSONArray().put("deepseek"))
                        .put("groups", JSONArray().put(JSONObject().put("id", "deepseek").put("name", "DeepSeek")
                            .put("models", JSONArray().put(JSONObject().put("id", "deepseek-chat").put("name", "DeepSeek Chat")
                                .put("reasoning", JSONObject().put("efforts", JSONArray().put(JSONObject().put("id", "high").put("name", "高"))))))))
                    "credentials/describe" -> JSONObject().put("DEEPSEEK_API_KEY", JSONObject().put("configured", true).put("writable", true).put("source", "file"))
                    "llm/listProviders" -> JSONArray().put(JSONObject().put("id", "deepseek").put("name", "DeepSeek"))
                    else -> JSONObject()
                }
            }
        }
        val api = DshSessionApi(client(rpc), rpc, DshMux(NoopCarrier()))
        val catalog = api.listModels()
        assertEquals("deepseek-chat", catalog.defaultSelection?.model)
        assertEquals("deepseek", catalog.models.single().provider)
        assertEquals("high", catalog.models.single().efforts.single().id)
        assertEquals(listOf("models/catalog", "session/modelCatalog"), rpc.calls.take(2).map { it.endpoint })

        api.setProviderKey("sk-test", "DEEPSEEK_API_KEY")
        assertEquals("credentials/set", rpc.calls.last().endpoint)
        assertEquals("sk-test", rpc.calls.last().args.getString("value"))
        val status = api.describeCredentials(listOf("DEEPSEEK_API_KEY"))
        assertTrue(status.getValue("DEEPSEEK_API_KEY").configured)
        assertTrue(status.getValue("DEEPSEEK_API_KEY").writable)

        rpc.handler = { _, _ -> JSONArray().put(JSONObject().put("id", "deepseek").put("name", "DeepSeek")) }
        assertEquals("DeepSeek", api.listProviders().single()["name"])

        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.setProviderKey("x", "bad-ref") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.setProviderKey("   ", "DEEPSEEK_API_KEY") } }
        Unit
    }

    private fun client(rpc: DshRpcCaller): DshClient = DshClient(
        connection = DshConnection("http://127.0.0.1:1"),
        rpc = rpc,
        carrier = NoopCarrier(),
        mux = DshMux(NoopCarrier()),
    )

    private data class Call(val endpoint: String, val args: JSONObject)

    private class RecordingRpc : DshRpcCaller {
        val calls = ArrayList<Call>()
        var handler: suspend (String, JSONObject) -> Any? = { _, _ -> JSONObject() }
        override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): Any? {
            calls += Call(endpoint, JSONObject(args.toString()))
            return handler(endpoint, args)
        }
        override suspend fun callResult(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult =
            RpcResult.Ok(call(endpoint, args, timeoutMs))
    }

    private class NoopCarrier : DshCarrier {
        override val kind = "noop"
        override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult = RpcResult.Ok(null)
        override suspend fun openLink(options: MuxOptions): DshMuxLink = throw DshTransportException("not used")
        override suspend fun close() = Unit
    }
}
