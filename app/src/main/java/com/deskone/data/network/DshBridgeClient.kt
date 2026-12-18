package com.deskone.data.network

import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.ModelProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/** DSH HTTP 能力协商与 Agent 通道 WebSocket 验证客户端。 */
class DshBridgeClient(private val client: OkHttpClient) {
    suspend fun capabilities(profile: ModelProfile, token: String?): JSONObject = withContext(Dispatchers.IO) {
        val base = normalizeBase(profile.baseUrl)
        val cookie = if (!token.isNullOrBlank()) loginForCookie(base, token) else null
        val request = HttpSupport.addCommonHeaders(Request.Builder().url("$base/dsh-go/v1/capabilities"))
            .apply { if (!cookie.isNullOrBlank()) header("Cookie", cookie) }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val hint = if (response.code == 401) "DSH 需要有效的启动 Token 或已登录会话" else raw.take(300)
                throw ModelRequestException("DSH 能力接口 HTTP ${response.code}: ${Redactor.message(hint, token)}", response.code)
            }
            JSONObject(raw)
        }
    }

    suspend fun testConnection(profile: ModelProfile, token: String?): ConnectionTestResult {
        val started = System.currentTimeMillis()
        return try {
            val base = normalizeBase(profile.baseUrl)
            val cookie = if (!token.isNullOrBlank()) loginForCookie(base, token) else null
            val caps = capabilities(profile, token)
            val version = caps.optInt("v", 0)
            val capabilityNames = caps.optJSONArray("capabilities")?.let { array ->
                (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            if (version <= 0) throw ModelRequestException("DSH 能力响应缺少协议主版本")
            val channelSummary = runCatching { probeAgentChannel(base, cookie) }.getOrElse { error ->
                "能力接口可用（v$version，${capabilityNames.size} 项），Agent 通道未验证：${Redactor.message(error.message, token)}"
            }
            val ok = channelSummary.startsWith("Agent 通道正常")
            val message = if (ok) "$channelSummary；协议 v$version，${capabilityNames.size} 项能力" else channelSummary
            ConnectionTestResult(true, ok, message, System.currentTimeMillis() - started)
        } catch (error: Exception) {
            ConnectionTestResult(false, false, Redactor.message(error.message, token), System.currentTimeMillis() - started)
        }
    }

    private suspend fun probeAgentChannel(base: String, cookie: String?): String {
        val wsBase = base.replaceFirst("http://", "ws://").replaceFirst("https://", "wss://")
        val url = "$wsBase/dsh-go/v1/agent-backends/channel"
        val reply = CompletableDeferred<JSONObject>()
        val builder = Request.Builder().url(url)
        if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
        val socket = client.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("id", 1).put("op", "list").put("lang", "zh").put("refresh", false).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (json.optInt("id", -1) == 1 && !reply.isCompleted) reply.complete(json)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!reply.isCompleted) reply.completeExceptionally(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!reply.isCompleted) reply.completeExceptionally(IllegalStateException("通道已关闭：$reason"))
            }
        })
        try {
            val json = withTimeout(12_000) { reply.await() }
            val error = json.optJSONObject("error")
            if (error != null || json.optBoolean("ok") == false) {
                throw ModelRequestException(Redactor.message(error?.optString("message") ?: json.toString()))
            }
            val result = json.optJSONObject("result") ?: JSONObject()
            val backends = result.optJSONArray("backends")?.length() ?: 0
            return "Agent 通道正常（列出 $backends 个后端）"
        } finally {
            socket.cancel()
        }
    }

    private fun loginForCookie(base: String, token: String): String? {
        val url = (base + "/").toHttpUrlOrNull()?.newBuilder()?.addQueryParameter("token", token)?.build() ?: return null
        val noRedirect = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val request = Request.Builder().url(url).header("User-Agent", "DeskOne/0.0.1 Android").get().build()
        return noRedirect.newCall(request).execute().use { response ->
            response.headers("Set-Cookie").firstOrNull()?.substringBefore(';')
        }
    }

    private fun normalizeBase(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) { "DSH 地址必须以 http:// 或 https:// 开头" }
        return trimmed
    }
}