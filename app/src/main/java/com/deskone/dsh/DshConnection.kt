package com.deskone.dsh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

data class DshCookie(
    val name: String,
    val value: String,
    val authority: String,
    val expiresAt: Long? = null,
) {
    val header: String get() = "$name=$value"
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean = expiresAt != null && expiresAt <= now
}

interface DshCookieStore {
    fun load(): DshCookie?
    fun save(cookie: DshCookie)
    fun clear()
}

data class DshHttpResponse(
    val statusCode: Int,
    val body: String,
    val contentType: String?,
    val headers: Map<String, List<String>>,
)

/** 到单个 dsh web Host 的连接；只带 Host / Cookie，从不生成 Origin。 */
class DshConnection(
    baseUrl: String,
    hostHeader: String? = null,
    initialCookie: DshCookie? = null,
    private val cookieStore: DshCookieStore? = null,
    private val client: OkHttpClient = defaultClient(),
    var launchToken: String? = null,
) {
    val baseUrl: HttpUrl = baseUrl.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("expected an http(s) URL: $baseUrl")
    private val hostOverride: String? = hostHeader?.takeIf { it.isNotBlank() }
    private val cookieRef = AtomicReference(initialCookie ?: cookieStore?.load())
    private val loginMutex = Mutex()

    var cookie: DshCookie?
        get() = cookieRef.get()
        set(value) {
            cookieRef.set(value)
            if (value == null) cookieStore?.clear() else cookieStore?.save(value)
        }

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

        /** OkHttp 的 newWebSocket 只接受 http/https URL，握手时自动升级成 WebSocket。 */
    fun webSocketUrl(path: String): HttpUrl = resolve(path)

    suspend fun login(token: String): DshCookie = loginMutex.withLock {
        val url = resolve("/").newBuilder().addQueryParameter("token", token).build()
        val request = Request.Builder()
            .url(url)
            .header("Host", authority)
            .get()
            .build()
        val response = withContext(Dispatchers.IO) {
            runCatching { noRedirectClient().newCall(request).execute() }
                .getOrElse { throw DshTransportException("login request failed: ${it.message}", it) }
        }
        response.use {
            val status = it.code
            if (status == 401) {
                throw DshHttpException(401, "launch token rejected (stale token, other dsh process, or wrong host:port)")
            }
            if (status != 302 && status != 303) {
                throw DshHttpException(status, "unexpected login response", it.body?.string().orEmpty())
            }
            val minted = it.headers("Set-Cookie")
                .mapNotNull { raw -> parseCookie(raw, authority) }
                .firstOrNull { parsed -> parsed.name.startsWith("dsh-auth-") }
                ?: throw DshProtocolException("login redirect carried no dsh-auth cookie")
            cookie = minted
            launchToken = token
            minted
        }
    }

    suspend fun ensureAuthenticated() {
        if (cookie != null && !cookie!!.isExpired()) return
        val token = launchToken ?: throw DshHttpException(401, "missing session cookie")
        login(token)
    }

    suspend fun postJson(path: String, body: JSONObject, timeoutMs: Long? = null): DshHttpResponse {
        val payload = body.toString()
        val request = Request.Builder()
            .url(resolve("/api/$path"))
            .header("Host", authority)
            .apply { cookie?.let { header("Cookie", it.header) } }
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val call = client.newBuilder().apply {
            if (timeoutMs != null) {
                readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            }
        }.build().newCall(request)
        val response = withContext(Dispatchers.IO) {
            runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP request failed: ${it.message}", it) }
        }
        return response.use { toResponse(it) }
    }

    /** 401 时用当前启动 token 重新登录一次；其他状态不主动重登。 */
    suspend fun postJsonWithRelogin(path: String, body: JSONObject, timeoutMs: Long? = null): DshHttpResponse {
        if (cookie == null) ensureAuthenticated()
        var response = postJson(path, body, timeoutMs)
        if (response.statusCode == 401) {
            val token = launchToken ?: throw DshHttpException(401, "not authenticated for $path", response.body)
            login(token)
            response = postJson(path, body, timeoutMs)
        }
        return response
    }

    /** GET 一个文本接口（外部 Agent 的 HTTP 路由）；401 时用当前启动 token 重新登录一次。 */
    suspend fun getText(
        path: String,
        query: Map<String, String> = emptyMap(),
        timeoutMs: Long? = null,
    ): DshHttpResponse {
        if (cookie == null) ensureAuthenticated()
        var response = getOnce(path, query, timeoutMs)
        if (response.statusCode == 401) {
            val token = launchToken ?: throw DshHttpException(401, "not authenticated for $path", response.body)
            login(token)
            response = getOnce(path, query, timeoutMs)
        }
        return response
    }

    /** GET 二进制内容（外部 Agent 事件里的图片）；401 同样重登一次。 */
    suspend fun getBytes(
        path: String,
        query: Map<String, String> = emptyMap(),
        timeoutMs: Long? = null,
        maxBytes: Long = 26L shl 20,
    ): ByteArray {
        if (cookie == null) ensureAuthenticated()
        var result = getBytesOnce(path, query, timeoutMs, maxBytes)
        if (result.first == 401) {
            val token = launchToken ?: throw DshHttpException(401, "not authenticated for $path")
            login(token)
            result = getBytesOnce(path, query, timeoutMs, maxBytes)
        }
        val (status, bytes) = result
        if (status != 200) throw DshRemoteException("agent-backends/http-$status", "$path answered $status")
        return bytes
    }

    private suspend fun getOnce(path: String, query: Map<String, String>, timeoutMs: Long?): DshHttpResponse {
        val request = Request.Builder()
            .url(queryUrl(path, query))
            .header("Host", authority)
            .apply { cookie?.let { header("Cookie", it.header) } }
            .header("Accept", "application/json")
            .get()
            .build()
        val call = client.newBuilder().apply {
            if (timeoutMs != null) callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        }.build().newCall(request)
        val response = withContext(Dispatchers.IO) {
            runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP request failed: ${it.message}", it) }
        }
        return response.use { toResponse(it) }
    }

    private suspend fun getBytesOnce(path: String, query: Map<String, String>, timeoutMs: Long?, maxBytes: Long): Pair<Int, ByteArray> {
        val request = Request.Builder()
            .url(queryUrl(path, query))
            .header("Host", authority)
            .apply { cookie?.let { header("Cookie", it.header) } }
            .header("Accept", "*/*")
            .get()
            .build()
        val call = client.newBuilder().apply {
            if (timeoutMs != null) callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        }.build().newCall(request)
        val response = withContext(Dispatchers.IO) {
            runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP request failed: ${it.message}", it) }
        }
        return response.use {
            val status = it.code
            val body = it.body
            val declared = body?.contentLength() ?: -1L
            if (status == 200 && declared in 0..maxBytes) {
                val bytes = withContext(Dispatchers.IO) { body!!.bytes() }
                if (bytes.size.toLong() <= maxBytes) return status to bytes
                throw DshProtocolException("response exceeds $maxBytes bytes: $path")
            }
            if (status == 200) {
                val bytes = withContext(Dispatchers.IO) { body?.bytes() ?: ByteArray(0) }
                if (bytes.size.toLong() <= maxBytes) return status to bytes
                throw DshProtocolException("response exceeds $maxBytes bytes: $path")
            }
            status to ByteArray(0)
        }
    }

    private fun queryUrl(path: String, query: Map<String, String>): HttpUrl {
        val base = resolve(path)
        if (query.isEmpty()) return base
        return base.newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
    }
    suspend fun postBytes(
        path: String,
        bytes: ByteArray,
        query: Map<String, String> = emptyMap(),
        timeoutMs: Long = 600_000L,
    ): DshHttpResponse {
        if (cookie == null) ensureAuthenticated()
        fun buildRequest(): Request {
            val url = resolve(path).newBuilder().apply {
                query.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            return Request.Builder()
                .url(url)
                .header("Host", authority)
                .apply { cookie?.let { header("Cookie", it.header) } }
                .header("Content-Type", "application/octet-stream")
                .header("Accept", "application/json")
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
        }
        suspend fun execute(): DshHttpResponse {
            val call = client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build().newCall(buildRequest())
            val response = withContext(Dispatchers.IO) {
                runCatching { call.execute() }.getOrElse { throw DshTransportException("HTTP upload failed: ${it.message}", it) }
            }
            return response.use { toResponse(it) }
        }
        var response = execute()
        if (response.statusCode == 401) {
            val token = launchToken ?: throw DshHttpException(401, "not authenticated for $path", response.body)
            login(token)
            response = execute()
        }
        return response
    }

    suspend fun connectWebSocket(path: String, pingIntervalMs: Long? = null): WebSocket {
        if (cookie == null) ensureAuthenticated()
        val url = webSocketUrl(path)
        val request = Request.Builder()
            .url(url)
            .header("Host", authority)
            .apply { cookie?.let { header("Cookie", it.header) } }
            .get()
            .build()
        val wsClient = client.newBuilder().apply {
            if (pingIntervalMs != null) pingInterval(pingIntervalMs, TimeUnit.MILLISECONDS)
        }.build()
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                wsClient.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        continuation.resume(webSocket)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (continuation.isActive) {
                            val status = response?.code
                            if (status != null) continuation.resumeWithException(
                                DshHttpException(status, "WebSocket upgrade refused: ${t.message}", response.body?.string().orEmpty())
                            ) else continuation.resumeWithException(
                                DshTransportException("WebSocket failed: ${t.message}", t)
                            )
                        }
                    }
                })
            }
        }
    }

    /** 用当前 cookie 打开一条 WebSocket，帧交给调用方的 listener。 */
    suspend fun openWebSocket(path: String, listener: WebSocketListener, pingIntervalMs: Long? = null): WebSocket {
        if (cookie == null) ensureAuthenticated()
        val request = Request.Builder()
            .url(webSocketUrl(path))
            .header("Host", authority)
            .apply { cookie?.let { header("Cookie", it.header) } }
            .get()
            .build()
        return client.newBuilder().apply {
            if (pingIntervalMs != null) pingInterval(pingIntervalMs, TimeUnit.MILLISECONDS)
        }.build().newWebSocket(request, listener)
    }

    fun isDirectLoopback(): Boolean {
        if (hostOverride != null) return false
        val host = baseUrl.host.lowercase(Locale.ROOT)
        if (host == "localhost") return true
        return runCatching { java.net.InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)
    }

    fun webSocketClient(pingIntervalMs: Long? = null): OkHttpClient = client.newBuilder().apply {
        if (pingIntervalMs != null) pingInterval(pingIntervalMs, TimeUnit.MILLISECONDS)
    }.build()

    suspend fun webSocketRequest(path: String): Request {
        if (cookie == null) ensureAuthenticated()
        return Request.Builder()
            .url(webSocketUrl(path))
            .header("Host", authority)
            .apply { cookie?.let { header("Cookie", it.header) } }
            .get()
            .build()
    }

    fun close() {
        // OkHttp calls own their socket; active mux links close explicitly.
    }

    private fun noRedirectClient(): OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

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

        internal fun parseCookie(raw: String, authority: String): DshCookie? {
            val parts = raw.split(';')
            val first = parts.firstOrNull() ?: return null
            val eq = first.indexOf('=')
            if (eq <= 0) return null
            val name = first.substring(0, eq).trim()
            val value = first.substring(eq + 1).trim()
            var expiresAt: Long? = null
            for (attribute in parts.drop(1)) {
                val at = attribute.indexOf('=')
                val key = (if (at < 0) attribute else attribute.substring(0, at)).trim().lowercase(Locale.ROOT)
                val attrValue = if (at < 0) "" else attribute.substring(at + 1).trim()
                if (key == "max-age") {
                    attrValue.toLongOrNull()?.let { expiresAt = System.currentTimeMillis() + it * 1000L }
                } else if (key == "expires" && expiresAt == null) {
                    expiresAt = parseHttpDate(attrValue)
                }
            }
            return DshCookie(name, value, authority, expiresAt)
        }

        private fun parseHttpDate(raw: String): Long? = runCatching {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            format.parse(raw)?.time
        }.getOrNull()
    }
}
