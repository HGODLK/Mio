// Modified for DeskOne: 从 dsh-go 5f65097 的连接层精简，只对独立 agent-host 使用 Bearer 鉴权。
package com.deskone.dsh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DshHttpResponse(
    val statusCode: Int,
    val body: String,
    val contentType: String?,
    val headers: Map<String, List<String>>,
)

/**
 * 到 agent-host 的连接。HTTP 与 WebSocket 统一带 host.json/stdout 提供的
 * `Authorization: Bearer <token>`；从不写 Origin（上游只在存在 Origin 时校验它）。
 */
class DshConnection(
    baseUrl: String,
    hostHeader: String? = null,
    private val client: OkHttpClient = defaultClient(),
    token: String? = null,
) {
    val baseUrl: HttpUrl = baseUrl.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("expected an http(s) URL: $baseUrl")
    private val hostOverride: String? = hostHeader?.takeIf { it.isNotBlank() }
    @Volatile var launchToken: String? = token?.takeIf { it.isNotBlank() }

    val authority: String get() = hostOverride ?: authorityOf(baseUrl)

    fun resolve(path: String): HttpUrl {
        val basePath = baseUrl.encodedPath.trimEnd('/')
        val normalized = if (path.startsWith('/')) path else "/$path"
        return baseUrl.newBuilder()
            .encodedPath((basePath + normalized).ifEmpty { "/" })
            .query(null)
            .fragment(null)
            .build()
    }

    /** OkHttp 的 newWebSocket 接受 http/https URL 并自动升级，不能传 ws://。 */
    fun webSocketUrl(path: String): HttpUrl = resolve(path)

    /** 纯请求构造，单测直接检查 Bearer 与“不生成 Origin”。 */
    internal fun authorizedRequest(path: String, query: Map<String, String> = emptyMap()): Request {
        val token = launchToken ?: throw DshHttpException(401, "missing agent-host token")
        val url = resolve(path).newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return Request.Builder()
            .url(url)
            .header("Host", authority)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
    }

    suspend fun getText(path: String, query: Map<String, String> = emptyMap(), timeoutMs: Long? = null): DshHttpResponse {
        val call = client.newBuilder().apply { if (timeoutMs != null) callTimeout(timeoutMs, TimeUnit.MILLISECONDS) }.build()
            .newCall(authorizedRequest(path, query))
        val response = withContext(Dispatchers.IO) {
            runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP request failed: ${it.message}", it) }
        }
        return response.use { toResponse(it) }
    }

    suspend fun getBytes(path: String, query: Map<String, String> = emptyMap(), timeoutMs: Long? = null, maxBytes: Long = 26L shl 20): ByteArray {
        val call = client.newBuilder().apply { if (timeoutMs != null) callTimeout(timeoutMs, TimeUnit.MILLISECONDS) }.build()
            .newCall(authorizedRequest(path, query).newBuilder().header("Accept", "*/*").build())
        val (status, bytes) = withContext(Dispatchers.IO) {
            runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP request failed: ${it.message}", it) }.use { response ->
                val body = response.body
                val declared = body?.contentLength() ?: -1L
                val read = if (response.code == 200) body?.bytes() ?: ByteArray(0) else ByteArray(0)
                if (response.code == 200 && (declared > maxBytes || read.size.toLong() > maxBytes)) {
                    throw DshProtocolException("response exceeds $maxBytes bytes: $path")
                }
                response.code to read
            }
        }
        if (status != 200) throw DshRemoteException("agent-backends/http-$status", "$path answered $status")
        return bytes
    }

    suspend fun postJson(path: String, body: JSONObject, timeoutMs: Long? = null): DshHttpResponse {
        val token = launchToken ?: throw DshHttpException(401, "missing agent-host token")
        val request = Request.Builder().url(resolve(path)).header("Host", authority)
            .header("Authorization", "Bearer $token").header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
        val call = client.newBuilder().apply { if (timeoutMs != null) callTimeout(timeoutMs, TimeUnit.MILLISECONDS) }.build().newCall(request)
        val response = withContext(Dispatchers.IO) {
            runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP request failed: ${it.message}", it) }
        }
        return response.use { toResponse(it) }
    }

    /** 打开已鉴权的 WebSocket；不设置 Origin，握手失败给出状态码。 */
    suspend fun openWebSocket(path: String, listener: WebSocketListener, pingIntervalMs: Long? = null): WebSocket {
        val request = authorizedRequest(path).newBuilder().header("Accept", "*/*").build()
        val wsClient = client.newBuilder().apply {
            if (pingIntervalMs != null) pingInterval(pingIntervalMs, TimeUnit.MILLISECONDS)
        }.build()
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val ws = wsClient.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        if (continuation.isActive) continuation.resume(webSocket)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(webSocket, text)
                    override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = listener.onMessage(webSocket, bytes)
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = listener.onClosing(webSocket, code, reason)
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed(webSocket, code, reason)

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (continuation.isActive) {
                            val status = response?.code
                            if (status != null) continuation.resumeWithException(DshHttpException(status, "WebSocket upgrade refused: ${t.message}", response.body?.string().orEmpty()))
                            else continuation.resumeWithException(DshTransportException("WebSocket failed: ${t.message}", t))
                        } else listener.onFailure(webSocket, t, response)
                    }
                })
                continuation.invokeOnCancellation { ws.cancel() }
            }
        }
    }

    fun close() = Unit

    private fun toResponse(response: Response): DshHttpResponse = DshHttpResponse(
        statusCode = response.code,
        body = response.body?.string().orEmpty(),
        contentType = response.header("Content-Type"),
        headers = response.headers.toMultimap(),
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

        internal fun authorityOf(uri: HttpUrl): String {
            val host = if (uri.host.contains(':')) "[${uri.host}]" else uri.host
            val defaultPort = if (uri.isHttps) 443 else 80
            return if (uri.port == defaultPort) host else "$host:${uri.port}"
        }
    }
}
