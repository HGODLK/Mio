package com.mio.dsh

import com.mio.core.model.ModelSourceRef
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/*
 * 外部 Agent 通道：/dsh-go/v1/agent-backends/channel。
 * 每个请求带自增 id，收到且只收到一个 {id, ok, result|error} 回复；
 * 服务端另外推送 events / closed / install-progress；数组形式的帧是节点之间的消息，直接忽略。
 * 会话属于 Host：断开只是脱离，回合继续跑；重连后 attach 拿回日志。输入绝不自动重发。
 */

sealed class AgentChannelPush {
    data class Events(
        val key: String,
        val events: List<JSONObject>,
        val turn: AgentTurnTarget?,
        val cost: AgentCost?,
    ) : AgentChannelPush()

    data class Closed(val key: String, val reason: String) : AgentChannelPush()
    data class InstallProgress(val progress: AgentInstallProgress) : AgentChannelPush()
    object Down : AgentChannelPush()
}

/** 一次提交后可查询的去向：received / accepted / refused / unknown。 */
data class AgentSubmission(val state: String?, val raw: JSONObject)

data class AgentQuestionAnswer(val selected: List<String> = emptyList(), val custom: String? = null)

/**
 * 一次 attach 的结果：附件本体 + 历史分页信息。
 * 旧主机不返回 hasMore/nextCursor，此时按整份日志处理（hasMore=false、nextCursor=null）；
 * 新主机在请求带 limit/before 时只回放一页，把 nextCursor 作为下一次 before 参数即可向前翻页。
 */
data class AgentHistoryAttachment(
    val attachment: AgentAttachment,
    val hasMore: Boolean = false,
    val nextCursor: Long? = null,
) {
    val session: AgentLiveSession get() = attachment.session
    val capabilities: AgentSessionCapabilities get() = attachment.capabilities
    val events: List<JSONObject> get() = attachment.events

    fun toAttachment(): AgentAttachment = attachment

    companion object {
        /** 没有分页语义的回复（create / resume / 旧主机）包装成整份历史。 */
        fun fromAttachment(attachment: AgentAttachment): AgentHistoryAttachment = AgentHistoryAttachment(attachment)

        fun fromJson(json: JSONObject): AgentHistoryAttachment {
            val attachment = AgentAttachment.fromJson(json)
            val cursor = if (json.has("nextCursor") && !json.isNull("nextCursor")) json.optLong("nextCursor").takeIf { it >= 0L } else null
            // 没有游标就没有可翻的上一页；旧主机缺字段时两者都落到 false / null。
            val more = json.optBoolean("hasMore", false) && cursor != null
            return AgentHistoryAttachment(attachment, more, if (more) cursor else null)
        }
    }
}

class AgentChannel(private val client: DshClient, private val scope: CoroutineScope) {
    private val _pushes = MutableSharedFlow<AgentChannelPush>(extraBufferCapacity = 256)
    val pushes: SharedFlow<AgentChannelPush> = _pushes.asSharedFlow()

    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject?>>()
    private val nextId = AtomicInteger(1)
    private val socketRef = AtomicReference<WebSocket?>(null)
    private val connectMutex = Mutex()

    @Volatile private var closed = false
    @Volatile private var lastDownNotified = false

    fun isClosed(): Boolean = closed

    private suspend fun socket(): WebSocket {
        if (closed) throw DshClosedException("agent channel closed")
        socketRef.get()?.let { return it }
        return connectMutex.withLock {
            if (closed) throw DshClosedException("agent channel closed")
            socketRef.get()?.let { return@withLock it }
            val ws = client.connection.openWebSocket(AGENT_BACKENDS_CHANNEL_PATH, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    lastDownNotified = false
                }

                override fun onMessage(webSocket: WebSocket, text: String) = onFrame(text)

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onSocketDown(webSocket)

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = onSocketDown(webSocket)
            })
            socketRef.set(ws)
            ws
        }
    }

    private fun onSocketDown(webSocket: WebSocket) {
        if (!socketRef.compareAndSet(webSocket, null)) return
        val failure = DshTransportException("agent channel dropped")
        val keys = pending.keys.toList()
        for (key in keys) pending.remove(key)?.completeExceptionally(failure)
        if (!closed) _pushes.tryEmit(AgentChannelPush.Down)
    }

    private fun onFrame(text: String) {
        val trimmed = text.trimStart()
        // 数组帧是节点之间的蜂巢消息，DeskOne 不接蜂巢，直接忽略。
        if (trimmed.startsWith("[")) {
            runCatching { JSONArray(trimmed) }
            return
        }
        val json = runCatching { JSONObject(trimmed) }.getOrNull() ?: return
        val id = if (json.has("id") && !json.isNull("id")) json.optInt("id") else null
        if (id != null) {
            val reply = pending.remove(id) ?: return
            if (json.optBoolean("ok", false)) {
                reply.complete(json.optJSONObject("result"))
            } else {
                val error = json.optJSONObject("error")
                reply.completeExceptionally(
                    DshRemoteException(
                        "agent-backends/${error?.str("code") ?: "failed"}",
                        error?.str("message").orEmpty(),
                    ),
                )
            }
            return
        }
        when (json.str("op")) {
            "events" -> _pushes.tryEmit(
                AgentChannelPush.Events(
                    key = json.str("key").orEmpty(),
                    events = (json.optJSONArray("events") ?: JSONArray()).objects(),
                    turn = turnTargetOf(json),
                    cost = json.optJSONObject("cost")?.let { value ->
                        val amount = value.optDouble("amount", Double.NaN)
                        if (amount.isNaN()) null else AgentCost(amount, value.str("currency") ?: "USD", value.str("source").orEmpty())
                    },
                ),
            )
            "closed" -> _pushes.tryEmit(AgentChannelPush.Closed(json.str("key").orEmpty(), json.str("reason") ?: "closed"))
            "install-progress" -> _pushes.tryEmit(AgentChannelPush.InstallProgress(AgentInstallProgress.fromJson(json)))
            else -> Unit
        }
    }

    /** 发一条 {id, op, ...args} 请求并等它的那一条回复。 */
    suspend fun request(op: String, args: JSONObject = JSONObject(), timeoutMs: Long = 90_000L): JSONObject? {
        if (closed) throw DshClosedException("agent channel closed")
        val ws = socket()
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject?>()
        pending[id] = deferred
        val frame = JSONObject().put("id", id).put("op", op)
        args.keys().forEach { key -> frame.put(key, args.get(key)) }
        if (!ws.send(frame.toString())) {
            pending.remove(id)
            onSocketDown(ws)
            throw DshTransportException("agent channel dropped")
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (timeout: TimeoutCancellationException) {
            throw DshTransportException("agent channel: $op timed out")
        } finally {
            pending.remove(id)
        }
    }

    // ── 后端与安装 ───────────────────────────────────────────────────────────

    suspend fun list(lang: String = "zh", refresh: Boolean = false, only: List<String>? = null, timeoutMs: Long = 90_000L): AgentBackendsSnapshot {
        val args = JSONObject().put("lang", lang).put("refresh", refresh)
        if (only != null) args.put("only", JSONArray(only))
        return AgentBackendsSnapshot.fromJson(request("list", args, timeoutMs) ?: JSONObject())
    }

    suspend fun install(backend: String, version: String? = null): AgentInstallResult =
        AgentInstallResult.fromJson(request("install", JSONObject().put("backend", backend).put("version", version), 10 * 60_000L) ?: JSONObject())

    suspend fun uninstall(backend: String): AgentInstallResult =
        AgentInstallResult.fromJson(request("uninstall", JSONObject().put("backend", backend), 3 * 60_000L) ?: JSONObject())

    suspend fun authStatus(backend: String, loginId: String? = null, includeUsage: Boolean = false): AgentBackendAuthView {
        val args = JSONObject().put("backend", backend).put("action", "status").put("includeUsage", includeUsage)
        if (loginId != null) args.put("loginId", loginId)
        return AgentBackendAuthView.fromJson(request("auth", args) ?: JSONObject())
    }

    suspend fun loginBackend(backend: String, force: Boolean = false, provider: String? = null, type: String? = null): AgentBackendAuthView {
        val args = JSONObject().put("backend", backend).put("action", "login")
        if (force) args.put("force", true)
        if (provider != null) args.put("provider", provider)
        if (type != null) args.put("type", type)
        return AgentBackendAuthView.fromJson(request("auth", args, 15 * 60_000L) ?: JSONObject())
    }

    suspend fun cancelBackendLogin(backend: String, loginId: String): AgentBackendAuthView =
        AgentBackendAuthView.fromJson(
            request("auth", JSONObject().put("backend", backend).put("action", "cancel").put("loginId", loginId)) ?: JSONObject(),
        )

    suspend fun submitBackendLoginCode(backend: String, loginId: String, code: String): AgentBackendAuthView =
        AgentBackendAuthView.fromJson(
            request("auth", JSONObject().put("backend", backend).put("action", "submit").put("loginId", loginId).put("code", code))
                ?: JSONObject(),
        )

    suspend fun logoutBackendProvider(backend: String, provider: String): AgentBackendAuthView =
        AgentBackendAuthView.fromJson(
            request("auth", JSONObject().put("backend", backend).put("action", "logout").put("provider", provider)) ?: JSONObject(),
        )

    // ── 会话 ─────────────────────────────────────────────────────────────────

    /** 新建一个外部 Agent 会话并拿回它的日志。 */
    suspend fun create(
        backend: String,
        cwd: String?,
        lang: String = "zh",
        mode: String? = null,
        source: ModelSourceRef? = null,
        prepared: Boolean = false,
        timeoutMs: Long = 90_000L,
    ): AgentAttachment {
        val target = JSONObject().put("kind", "create")
        if (!cwd.isNullOrEmpty()) target.put("cwd", cwd)
        val args = JSONObject().put("backend", backend).put("target", target).put("lang", lang)
        if (!mode.isNullOrEmpty()) args.put("mode", mode)
        if (source != null) args.put("source", source.toJson())
        if (prepared) args.put("prepared", true)
        return AgentAttachment.fromJson(request("open", args, timeoutMs) ?: JSONObject())
    }

    suspend fun resume(
        backend: String,
        sessionId: String,
        cwd: String? = null,
        lang: String = "zh",
        mode: String? = null,
        source: ModelSourceRef? = null,
        timeoutMs: Long = 90_000L,
    ): AgentAttachment {
        val target = JSONObject().put("kind", "resume").put("sessionId", sessionId)
        if (!cwd.isNullOrEmpty()) target.put("cwd", cwd)
        val args = JSONObject().put("backend", backend).put("target", target).put("lang", lang)
        if (!mode.isNullOrEmpty()) args.put("mode", mode)
        if (source != null) args.put("source", source.toJson())
        return AgentAttachment.fromJson(request("open", args, timeoutMs) ?: JSONObject())
    }

    /**
     * attach 会话并取回历史窗口。limit/before 都为空时与旧版完全一致（整份日志）；
     * 给出 limit（按回合块计数）或 before（上一页的 nextCursor）时只回放一页，并在返回值里带回 hasMore/nextCursor。
     * 旧主机忽略未知字段并回放整份日志，此时 hasMore=false、nextCursor=null。
     */
    suspend fun attach(key: String, limit: Int? = null, before: Long? = null): AgentHistoryAttachment {
        val args = JSONObject().put("key", key)
        if (limit != null) args.put("limit", limit)
        if (before != null) args.put("before", before)
        return AgentHistoryAttachment.fromJson(request("attach", args, 90_000L) ?: JSONObject())
    }

    suspend fun detach(key: String) {
        request("detach", JSONObject().put("key", key))
    }

    suspend fun close(key: String) {
        request("close", JSONObject().put("key", key))
    }

    /** 只回收主机确认仍未使用的预备会话；正式会话由主机拒绝。 */
    suspend fun discardPrepared(key: String): Boolean =
        request("prepared-discard", JSONObject().put("key", key), 30_000L)?.optBoolean("discarded", false) == true

    suspend fun closeAll(backend: String? = null): Int {
        val args = JSONObject()
        if (backend != null) args.put("backend", backend)
        return request("close-all", args)?.optInt("closed") ?: 0
    }

    suspend fun sessions(backend: String, cwd: String? = null, lang: String = "zh"): List<AgentSessionSummary> {
        val args = JSONObject().put("backend", backend).put("lang", lang)
        if (!cwd.isNullOrEmpty()) args.put("cwd", cwd)
        val result = request("sessions", args, 45_000L) ?: JSONObject()
        return (result.optJSONArray("sessions") ?: JSONArray()).objects().map(AgentSessionSummary::fromJson)
    }

    suspend fun viewedImage(key: String, id: String): ByteArray =
        client.connection.getBytes("/dsh-go/v1/agent-backends/image", mapOf("key" to key, "id" to id), timeoutMs = 8000)

    suspend fun capabilities(key: String): AgentSessionCapabilities =
        AgentSessionCapabilities.fromJson(request("capabilities", JSONObject().put("key", key)) ?: JSONObject())

    suspend fun submit(
        key: String,
        text: String,
        clientMessageId: String,
        placement: String = "turn",
        images: List<AgentInputImage> = emptyList(),
    ): AgentSubmitReceipt {
        val input = JSONObject().put("text", text).put("clientMessageId", clientMessageId)
        if (images.isNotEmpty()) {
            input.put("images", JSONArray().apply {
                images.forEach { image ->
                    put(JSONObject().put("mediaType", image.mediaType).put("base64", image.base64).apply {
                        if (image.name != null) put("name", image.name)
                    })
                }
            })
        }
        val args = JSONObject().put("key", key).put("input", input).put("placement", placement)
        return AgentSubmitReceipt.fromJson(request("submit", args) ?: JSONObject())
    }

    /** 取消用户看到的那个回合；unknown / failed 时抛错，界面提示结果不确定。 */
    suspend fun cancel(key: String, turn: AgentTurnTarget? = null, cause: String? = null) {
        val args = JSONObject().put("key", key)
        if (cause == "interrupt") args.put("cause", "interrupt")
        if (turn != null) {
            args.put("target", JSONObject().put("instanceId", turn.instanceId).put("turnToken", turn.turnToken))
        }
        val receipt = request("cancel", args, 60_000L) ?: JSONObject()
        val outcome = receipt.str("outcome")
        if (outcome == "unknown" || outcome == "failed") {
            throw DshRemoteException(
                if (outcome == "unknown") "agent-backends/cancel-result-unknown" else "agent-backends/cancel-failed",
                receipt.obj("error")?.str("message") ?: "The Host reported the cancellation as $outcome",
            )
        }
    }

    suspend fun submission(key: String, clientMessageId: String): AgentSubmission {
        val result = request("submission", JSONObject().put("key", key).put("clientMessageId", clientMessageId)) ?: JSONObject()
        return AgentSubmission(state = result.str("state"), raw = result)
    }

    // ── 审批、提问与会话控制 ─────────────────────────────────────────────────

    suspend fun permission(
        key: String,
        requestId: String,
        decision: String,
        optionId: String? = null,
        message: String? = null,
    ): String? {
        val payload = JSONObject().put("kind", decision)
        if (decision == "allow-always" && !optionId.isNullOrEmpty()) payload.put("optionId", optionId)
        val trimmed = message?.trim()
        if (decision == "reject" && !trimmed.isNullOrEmpty()) payload.put("message", trimmed)
        val result = request(
            "permission",
            JSONObject().put("key", key).put("requestId", requestId).put("decision", payload),
        )
        return result?.str("already")
    }

    suspend fun question(key: String, requestId: String, answers: List<AgentQuestionAnswer>?) {
        val args = JSONObject().put("key", key).put("requestId", requestId)
        if (answers == null) {
            args.put("answers", JSONObject.NULL)
        } else {
            args.put("answers", JSONObject().put("answers", JSONArray().apply {
                answers.forEach { answer ->
                    put(JSONObject().put("selected", JSONArray(answer.selected)).apply {
                        if (!answer.custom.isNullOrEmpty()) put("custom", answer.custom)
                    })
                }
            }))
        }
        request("question", args)
    }

    suspend fun setModel(key: String, model: String): Boolean =
        request("model", JSONObject().put("key", key).put("model", model))?.str("kind") == "switched"

    suspend fun setMode(key: String, mode: String): Pair<String, Boolean> {
        val reply = request("mode", JSONObject().put("key", key).put("mode", mode)) ?: JSONObject()
        return (reply.str("mode") ?: mode) to (reply.optBoolean("synthetic", false) || reply.optBoolean("syntheticBypass", false))
    }

    suspend fun setEffort(key: String, effort: String?) {
        request("effort", JSONObject().put("key", key).put("effort", effort ?: JSONObject.NULL))
    }

    suspend fun fork(key: String, anchor: String? = null): String {
        val args = JSONObject().put("key", key)
        if (!anchor.isNullOrBlank()) args.put("anchor", anchor)
        val result = checkNotNull(request("fork", args, 90_000L))
        val backend = result.getString("backendId")
        val session = result.getString("sessionId")
        require(backend == key.substringBefore('/') && session.isNotBlank() && "$backend/$session" != key)
        return "$backend/$session"
    }

    /** 原生回退到某条消息之前（只回退对话上下文），返回同一来源下的新会话 key；原线程由调用方继续使用。 */
    suspend fun rewind(key: String, anchor: String): String {
        require(anchor.isNotBlank()) { "缺少后端消息定位信息" }
        val result = checkNotNull(request("rewind", JSONObject().put("key", key).put("anchor", anchor), 90_000L))
        val backend = result.getString("backendId")
        val session = result.getString("sessionId")
        require(backend == key.substringBefore('/') && session.isNotBlank() && "$backend/$session" != key) { "后端返回了无效的回退会话" }
        return "$backend/$session"
    }

    suspend fun compact(key: String) {
        request("compact", JSONObject().put("key", key), 5 * 60_000L)
    }

    suspend fun context(key: String, full: Boolean = false): JSONObject? {
        val args = JSONObject().put("key", key)
        if (full) args.put("detail", "full")
        return request("context", args)
    }

    suspend fun rename(key: String, title: String) {
        request("rename", JSONObject().put("key", key).put("title", title))
    }

    /** 用会话当前的服务与模型生成标题，不改会话；后端没有独立问答能力时抛出不支持。 */
    suspend fun title(key: String, text: String): String? = try {
        request("title", JSONObject().put("key", key).put("text", text), 60_000L)?.optString("title")?.takeIf { it.isNotBlank() }
    } catch (error: DshRemoteException) {
        if (error.code == "unsupported") throw UnsupportedOperationException(error.message, error)
        throw error
    }

    // ── 子代理 ───────────────────────────────────────────────────────────────

    /** 停止一个子代理；false 表示后端不认得这个 id（能力标志 subagents）。 */
    suspend fun sendToSubagent(key: String, agentId: String, text: String): String =
        request("subagent-send", JSONObject().put("key", key).put("agentId", agentId).put("text", text))
            ?.optString("state").orEmpty()

    suspend fun subagentStop(key: String, agentId: String): Boolean =
        request("subagent-stop", JSONObject().put("key", key).put("agentId", agentId), 30_000L)
            ?.optBoolean("stopped", false) == true

    /** 读取一个子代理自己的对话记录；window 为空取最新一页（能力标志 subagentHistory）。 */
    suspend fun subagentHistory(key: String, agentId: String, window: AgentSubagentWindow? = null): AgentSubagentHistoryPage {
        val args = JSONObject().put("key", key).put("agentId", agentId)
        if (window != null) args.put("window", window.toJson())
        return AgentSubagentHistoryPage.fromJson(request("subagent-history", args, 60_000L) ?: JSONObject())
    }

    // ── API Key 与模型渠道 ───────────────────────────────────────────────────

    suspend fun apiKeys(backend: String): AgentApiKeys =
        AgentApiKeys.fromJson(request("api-keys", JSONObject().put("backend", backend)) ?: JSONObject())

    suspend fun saveApiKey(
        backend: String,
        name: String,
        key: String,
        baseUrl: String? = null,
        model: String? = null,
        api: String? = null,
    ): AgentApiKeys {
        val args = JSONObject().put("backend", backend).put("name", name).put("key", key)
        if (!baseUrl.isNullOrBlank()) args.put("baseUrl", baseUrl.trim())
        if (!model.isNullOrBlank()) args.put("model", model.trim())
        if (!api.isNullOrBlank()) args.put("api", api.trim())
        return AgentApiKeys.fromJson(request("api-key-save", args) ?: JSONObject())
    }

    suspend fun useApiKey(backend: String, keyId: String?): AgentApiKeys =
        AgentApiKeys.fromJson(
            request("api-key-use", JSONObject().put("backend", backend).put("keyId", keyId ?: JSONObject.NULL)) ?: JSONObject(),
        )

    suspend fun removeApiKey(backend: String, id: String): AgentApiKeys =
        AgentApiKeys.fromJson(request("api-key-remove", JSONObject().put("backend", backend).put("keyId", id)) ?: JSONObject())

    suspend fun channels(): AgentModelChannels =
        AgentModelChannels.fromJson(request("channels", JSONObject()) ?: JSONObject())

    suspend fun saveChannel(
        id: String?,
        name: String,
        endpoints: Map<String, String>,
        models: List<String>,
        key: String? = null,
    ): JSONObject? {
        val args = JSONObject().put("name", name).put("endpoints", JSONObject(endpoints)).put("models", JSONArray(models))
        if (!id.isNullOrEmpty()) args.put("channelId", id)
        if (!key.isNullOrEmpty()) args.put("key", key)
        return request("channel-save", args, 2 * 60_000L)
    }

    suspend fun channelUse(channelId: String?, backend: String, on: Boolean, restartLive: Boolean = false): JSONObject? =
        request(
            "channel-use",
            JSONObject().put("channelId", channelId ?: JSONObject.NULL).put("backend", backend).put("on", on).put("restartLive", restartLive),
            2 * 60_000L,
        )

    suspend fun channelRemove(channelId: String) {
        request("channel-remove", JSONObject().put("channelId", channelId), 2 * 60_000L)
    }

    suspend fun channelModels(
        channelId: String? = null,
        endpoints: Map<String, String>? = null,
        key: String? = null,
        authHeader: String? = null,
        headers: Map<String, String>? = null,
    ): List<String> {
        val args = JSONObject()
        if (!channelId.isNullOrEmpty()) args.put("channelId", channelId)
        if (endpoints != null) args.put("endpoints", JSONObject(endpoints))
        if (!key.isNullOrEmpty()) args.put("key", key)
        if (!authHeader.isNullOrEmpty()) args.put("authHeader", authHeader)
        if (!headers.isNullOrEmpty()) args.put("headers", JSONObject(headers))
        return request("channel-models", args, 45_000L)?.strList("models").orEmpty()
    }

    suspend fun channelTest(
        channelId: String? = null,
        probe: String = "auto",
        protocol: String? = null,
        baseUrl: String? = null,
        key: String? = null,
        model: String? = null,
        authHeader: String? = null,
        headers: Map<String, String>? = null,
    ): AgentChannelTestResult {
        val args = JSONObject().put("probe", probe)
        if (channelId != null) args.put("channelId", channelId)
        if (!protocol.isNullOrEmpty()) args.put("protocol", protocol)
        if (baseUrl != null) args.put("baseUrl", baseUrl)
        if (!key.isNullOrEmpty()) args.put("key", key)
        if (!model.isNullOrEmpty()) args.put("model", model)
        if (!authHeader.isNullOrEmpty()) args.put("authHeader", authHeader)
        if (!headers.isNullOrEmpty()) args.put("headers", JSONObject(headers))
        return AgentChannelTestResult.fromJson(request("channel-test", args, 40_000L) ?: JSONObject())
    }

    fun dispose() {
        closed = true
        val ws = socketRef.getAndSet(null)
        val failure = DshClosedException("agent channel closed")
        pending.keys.toList().forEach { pending.remove(it)?.completeExceptionally(failure) }
        runCatching { ws?.close(1000, "dispose") }
        Unit
    }
}

/** 提交输入时携带的一张图片。 */
data class AgentInputImage(val mediaType: String, val base64: String, val name: String? = null)
