package com.mio.dsh

import com.mio.core.model.ModelSourceRef
import org.json.JSONArray
import org.json.JSONObject

/*
 * 外部 Agent（Claude Code / Codex / Antigravity 等 ACP 后端）的 HTTP 与模型。
 * 端口自上游 dsh-go 固定提交 5f65097 的 packages/dsh_client/lib/src/agent_backends_api.dart、
 * agent_host_ops.dart、agent_backends_wsl.dart；协议本身由引擎里的 dsh-go-bridge 提供。
 */

const val AGENT_BACKENDS_PATH = "/dsh-go/v1/agent-backends"
const val AGENT_BACKENDS_SESSIONS_PATH = "$AGENT_BACKENDS_PATH/sessions"
const val AGENT_BACKENDS_IMAGE_PATH = "$AGENT_BACKENDS_PATH/image"
const val AGENT_BACKENDS_CHANNEL_PATH = "$AGENT_BACKENDS_PATH/channel"

internal fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val value = optString(key)
    return value.takeIf { it.isNotEmpty() }
}

internal fun JSONObject.strList(key: String): List<String> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { it.isNotEmpty() } }
}

internal fun JSONObject.obj(key: String): JSONObject? = if (has(key) && !isNull(key)) optJSONObject(key) else null

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONObject.boolOrNull(key: String): Boolean? = if (has(key) && !isNull(key)) optBoolean(key) else null

data class AgentApiKeyInfo(
    val id: String,
    val name: String,
    val baseUrl: String?,
    val model: String?,
    val keyTail: String?,
    val api: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentApiKeyInfo = AgentApiKeyInfo(
            id = json.str("id").orEmpty(),
            name = json.str("name").orEmpty(),
            baseUrl = json.str("baseUrl"),
            model = json.str("model"),
            keyTail = json.str("keyTail"),
            api = json.str("api"),
        )
    }
}

data class AgentActiveChannelSummary(
    val id: String,
    val name: String,
    val transport: String = "gateway",
    val protocol: String? = null,
    val host: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentActiveChannelSummary = AgentActiveChannelSummary(
            id = json.str("id").orEmpty(),
            name = json.str("name") ?: json.str("id").orEmpty(),
            transport = json.str("transport") ?: "gateway",
            protocol = json.str("protocol"),
            host = json.str("host"),
        )
    }
}

/** 一个外部 Agent 后端，以及 Host 检测到的安装 / 登录状态。 */
data class AgentBackendInfo(
    val id: String,
    val label: String,
    val acp: Boolean,
    val installed: Boolean,
    val auth: String? = null,
    val version: String? = null,
    val hint: String? = null,
    val stale: Boolean = false,
    val loginInSession: Boolean = false,
    val installVersion: String? = null,
    val resumable: Boolean = false,
    val apiKey: AgentApiKeyInfo? = null,
    val activeChannel: AgentActiveChannelSummary? = null,
    val oauth: String? = null,
    val status: String? = null,
    val diagnostic: String? = null,
) {
    val authMissing: Boolean get() = auth == "missing"
    val authOk: Boolean get() = auth == "ok"

    companion object {
        fun fromJson(json: JSONObject): AgentBackendInfo {
            val id = json.str("id") ?: throw DshProtocolException("agent-backends: backend without id")
            return AgentBackendInfo(
                id = id,
                label = json.str("label") ?: id,
                acp = json.str("kind") == "acp",
                installed = json.optBoolean("installed", false),
                auth = json.str("auth"),
                version = json.str("version"),
                hint = json.str("hint"),
                stale = json.optBoolean("stale", false),
                loginInSession = json.optBoolean("loginInSession", false),
                installVersion = json.obj("install")?.str("version"),
                resumable = json.optBoolean("resumable", false),
                apiKey = json.obj("apiKey")?.let(AgentApiKeyInfo::fromJson),
                activeChannel = json.obj("activeChannel")?.let(AgentActiveChannelSummary::fromJson),
                oauth = json.str("oauth"),
                status = json.str("status"),
                diagnostic = json.str("diagnostic"),
            )
        }
    }
}

/** Host 承认的某个会话正在跑的回合，取消时用它指认，避免误伤之后的回合。 */
data class AgentTurnTarget(val instanceId: String, val turnToken: Long)

data class AgentCost(val amount: Double, val currency: String, val source: String)

/** 仍在 Host 上运行（或等待）的外部 Agent 会话。 */
data class AgentLiveSession(
    val key: String,
    val backendId: String,
    val sessionId: String,
    val cwd: String,
    val status: String = "idle",
    val model: String? = null,
    val title: String? = null,
    val turn: AgentTurnTarget? = null,
    val cost: AgentCost? = null,
    val startedAt: Long? = null,
    val lastActive: Long? = null,
    val clients: Int? = null,
    /** 主机侧标记：客户端创建但尚未收到输入的预备会话。 */
    val prepared: Boolean = false,
    /** 主机会话固定绑定的模型来源；旧会话为 null。 */
    val source: ModelSourceRef? = null,
) {
    val running: Boolean get() = status == "running" || status == "requires-action"

    companion object {
        fun fromJson(json: JSONObject): AgentLiveSession {
            val cost = json.obj("cost")?.let { value ->
                val amount = value.optDouble("amount", Double.NaN)
                val currency = value.str("currency")
                val source = value.str("source")
                if (amount.isNaN() || currency == null || source == null) null else AgentCost(amount, currency, source)
            }
            return AgentLiveSession(
                key = json.str("key").orEmpty(),
                backendId = json.str("backendId").orEmpty(),
                sessionId = json.str("sessionId").orEmpty(),
                cwd = json.str("cwd").orEmpty(),
                status = json.str("status") ?: "idle",
                model = json.str("model"),
                title = json.str("title"),
                turn = turnTargetOf(json),
                cost = cost,
                startedAt = json.optLong("startedAt", 0).takeIf { it > 0 },
                lastActive = json.optLong("lastActive", 0).takeIf { it > 0 },
                clients = if (json.has("clients") && !json.isNull("clients")) json.optInt("clients") else null,
                prepared = json.optBoolean("prepared", false),
                source = ModelSourceRef.fromJson(json.obj("source")),
            )
        }
    }
}

internal fun turnTargetOf(json: JSONObject): AgentTurnTarget? {
    val instanceId = json.str("instanceId") ?: return null
    val token = json.obj("activeTurn")?.optLong("turnToken") ?: json.obj("turn")?.optLong("turnToken") ?: return null
    return AgentTurnTarget(instanceId, token)
}

data class AgentBackendsSnapshot(
    val backends: List<AgentBackendInfo> = emptyList(),
    val live: List<AgentLiveSession> = emptyList(),
) {
    companion object {
        fun fromJson(json: JSONObject): AgentBackendsSnapshot = AgentBackendsSnapshot(
            backends = (json.optJSONArray("backends") ?: JSONArray()).objects().map(AgentBackendInfo::fromJson),
            live = (json.optJSONArray("live") ?: JSONArray()).objects().map(AgentLiveSession::fromJson),
        )
    }
}

/** 某个后端已保存、可以恢复的会话。 */
data class AgentSessionSummary(
    val id: String,
    val title: String,
    val cwd: String,
    val updatedAt: Long?,
    val model: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentSessionSummary = AgentSessionSummary(
            id = json.str("id").orEmpty(),
            title = json.str("title").orEmpty(),
            cwd = json.str("cwd").orEmpty(),
            updatedAt = json.optLong("updatedAt", 0).takeIf { it > 0 },
            model = json.str("model"),
        )
    }
}

/** 模型、权限模式、思考强度这类可从会话里切换的选项。 */
data class AgentOption(val id: String, val label: String, val description: String? = null) {
    companion object {
        fun fromJson(json: JSONObject): AgentOption = AgentOption(
            id = json.str("id").orEmpty(),
            label = json.str("label") ?: json.str("id").orEmpty(),
            description = json.str("description"),
        )
    }
}

data class AgentSessionCapabilities(
    val permissions: Boolean = false,
    val questions: Boolean = false,
    val model: String? = null,
    val models: List<AgentOption> = emptyList(),
    val mode: String? = null,
    val modes: List<AgentOption> = emptyList(),
    val syntheticBypass: Boolean = false,
    val effort: String? = null,
    val efforts: List<AgentOption> = emptyList(),
    val fork: Boolean = false,
    /** 后端支持原生回退对话（编辑已发送消息时使用），不包含工作区文件回滚。 */
    val rewind: Boolean = false,
    val compact: Boolean = false,
    val context: Boolean = false,
    val rename: Boolean = false,
    val queues: Boolean = false,
    /** 后端可停止子代理（subagent-stop）。 */
    val subagents: Boolean = false,
    /** 后端可按页读取子代理自己的对话记录（subagent-history）。 */
    val subagentHistory: Boolean = false,
    /** 主机按当前会话/模型声明的图片限制；null 表示该后端或模型不收图片。 */
    val images: AgentImageCapabilities? = null,
    val browserKey: String? = null,
    val source: ModelSourceRef? = null,
) {
    val canSwitchModel: Boolean get() = models.isNotEmpty()

    companion object {
        fun fromJson(json: JSONObject): AgentSessionCapabilities {
            val models = json.obj("models")
            val modes = json.obj("modes")
            val effort = json.obj("effort")
            return AgentSessionCapabilities(
                browserKey = json.str("browserKey"),
                source = ModelSourceRef.fromJson(json.obj("source")),
                permissions = json.optBoolean("permissions", false),
                questions = json.optBoolean("questions", false),
                model = models?.str("current"),
                models = (models?.optJSONArray("options") ?: JSONArray()).objects().map(AgentOption::fromJson),
                mode = modes?.str("current") ?: json.str("mode"),
                modes = (modes?.optJSONArray("options") ?: JSONArray()).objects().map(AgentOption::fromJson),
                syntheticBypass = json.optBoolean("syntheticBypass", false) || modes?.optBoolean("syntheticBypass", false) == true,
                effort = effort?.str("current"),
                efforts = (effort?.optJSONArray("levels") ?: JSONArray()).objects().map(AgentOption::fromJson),
                fork = json.optBoolean("fork", false),
                rewind = json.optBoolean("rewind", false),
                compact = json.optBoolean("compact", false),
                context = json.optBoolean("context", false),
                rename = json.optBoolean("rename", false),
                queues = json.optBoolean("queues", false),
                subagents = json.optBoolean("subagents", false),
                subagentHistory = json.optBoolean("subagentHistory", false),
                images = json.obj("images")?.let(AgentImageCapabilities::fromJson),
            )
        }
    }
}

data class AgentImageCapabilities(
    val mediaTypes: List<String> = emptyList(),
    val maxImageBytes: Long = 0L,
    val maxImagesPerMessage: Int = 0,
    val maxMessageImageBytes: Long = 0L,
    val maxImageDimension: Int = 0,
    val maxImagePixels: Long = 0L,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentImageCapabilities = AgentImageCapabilities(
            mediaTypes = json.strList("mediaTypes"),
            maxImageBytes = json.optLong("maxImageBytes", 0L),
            maxImagesPerMessage = json.optInt("maxImagesPerMessage", 0),
            maxMessageImageBytes = json.optLong("maxMessageImageBytes", 0L),
            maxImageDimension = json.optInt("maxImageDimension", 0),
            maxImagePixels = json.optLong("maxImagePixels", 0L),
        )
    }
}

/** open / attach 的回复：会话身份、能力，以及到目前为止的完整日志。 */
data class AgentAttachment(
    val session: AgentLiveSession,
    val capabilities: AgentSessionCapabilities,
    val events: List<JSONObject>,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentAttachment {
            val capabilities = AgentSessionCapabilities.fromJson(json.obj("capabilities") ?: JSONObject())
            val synthetic = json.optBoolean("syntheticBypass", false)
            return AgentAttachment(
                session = AgentLiveSession.fromJson(json),
                capabilities = if (synthetic && !capabilities.syntheticBypass) capabilities.copy(syntheticBypass = true) else capabilities,
                events = (json.optJSONArray("events") ?: JSONArray()).objects(),
            )
        }
    }
}

/** 一次 submit 的去向；dropped 表示后端确认它绝对没有跑。 */
data class AgentSubmitReceipt(val accepted: Boolean, val reason: String? = null, val dropped: Boolean = false) {
    companion object {
        fun fromJson(json: JSONObject): AgentSubmitReceipt = AgentSubmitReceipt(
            accepted = json.optBoolean("accepted", false),
            reason = json.str("reason"),
            dropped = json.optBoolean("dropped", false),
        )
    }
}

data class AgentInstallResult(val ok: Boolean, val tail: List<String> = emptyList()) {
    companion object {
        fun fromJson(json: JSONObject): AgentInstallResult = AgentInstallResult(
            ok = json.optBoolean("ok", false),
            tail = json.strList("tail"),
        )
    }
}

data class AgentInstallProgress(
    val backend: String,
    val stage: String,
    val requestId: Int? = null,
    val manager: String? = null,
    val text: String? = null,
    val registry: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentInstallProgress = AgentInstallProgress(
            backend = json.str("backend").orEmpty(),
            stage = json.str("stage").orEmpty(),
            requestId = if (json.has("requestId") && !json.isNull("requestId")) json.optInt("requestId") else null,
            manager = json.str("manager"),
            text = json.str("text"),
            registry = json.str("registry"),
        )
    }
}

data class AgentAuthPrompt(
    val type: String,
    val message: String,
    val placeholder: String? = null,
    val options: List<AgentOption> = emptyList(),
) {
    companion object {
        fun fromJson(json: JSONObject?): AgentAuthPrompt? {
            val type = json?.str("type") ?: return null
            return AgentAuthPrompt(
                type = type,
                message = json.str("message").orEmpty(),
                placeholder = json.str("placeholder"),
                options = (json.optJSONArray("options") ?: JSONArray()).objects().map(AgentOption::fromJson),
            )
        }
    }
}

data class AgentAuthProvider(
    val id: String,
    val name: String,
    val signIn: String? = null,
    val ready: Boolean = false,
    val via: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentAuthProvider = AgentAuthProvider(
            id = json.str("id").orEmpty(),
            name = json.str("name").orEmpty(),
            signIn = json.str("signIn"),
            ready = json.str("state") == "ready",
            via = json.str("via"),
        )
    }
}

/** auth 操作的回复：某后端在 Host 上的登录状态或正在进行的一次登录。 */
data class QuotaWindow(val group: String, val name: String, val remaining: Int, val reset: Long)

data class AgentBackendAuthView(
    val backend: String = "",
    val method: String = "",
    val command: String = "",
    val canLogin: Boolean = false,
    val requiresTerminal: Boolean = false,
    val auth: String? = null,
    val loginId: String? = null,
    val state: String? = null,
    val url: String? = null,
    val code: String? = null,
    val input: String? = null,
    val error: String? = null,
    val tail: List<String> = emptyList(),
    val providers: List<AgentAuthProvider> = emptyList(),
    val provider: String? = null,
    val message: String? = null,
    val prompt: AgentAuthPrompt? = null,
    val balance: String? = null,
    val windows: List<QuotaWindow> = emptyList(),
) {
    companion object {
        fun fromJson(json: JSONObject): AgentBackendAuthView = AgentBackendAuthView(
            backend = json.str("backend").orEmpty(),
            method = json.str("method").orEmpty(),
            command = json.str("command").orEmpty(),
            balance = json.str("balance"),
            windows = (json.optJSONArray("windows") ?: JSONArray()).objects().mapNotNull { row ->
                val used = row.optDouble("utilization")
                if (!used.isFinite()) return@mapNotNull null
                val reset = row.optLong("resetsAt")
                QuotaWindow(row.optString("group"), row.optString("name"),
                    Math.round((1 - used.coerceIn(0.0, 1.0)) * 100).toInt(),
                    if (reset in 1..9999999999L) reset * 1000 else reset)
            },
            canLogin = json.optBoolean("login", false),
            requiresTerminal = json.optBoolean("requiresTerminal", false),
            auth = json.str("auth"),
            loginId = json.str("loginId"),
            state = json.str("state"),
            url = json.str("url"),
            code = json.str("code"),
            input = json.str("input"),
            error = json.str("error"),
            tail = json.strList("tail"),
            providers = (json.optJSONArray("providers") ?: JSONArray()).objects().map(AgentAuthProvider::fromJson),
            provider = json.str("provider"),
            message = json.str("message"),
            prompt = AgentAuthPrompt.fromJson(json.optJSONObject("prompt")),
        )
    }
}

/** 某个后端保存的 API Key 列表；active 为空表示新会话走账号登录。 */
data class AgentApiKeys(
    val backend: String = "",
    val active: String? = null,
    val keys: List<AgentApiKeyInfo> = emptyList(),
) {
    companion object {
        fun fromJson(json: JSONObject): AgentApiKeys = AgentApiKeys(
            backend = json.str("backend").orEmpty(),
            active = json.str("active"),
            keys = (json.optJSONArray("keys") ?: JSONArray()).objects().map(AgentApiKeyInfo::fromJson),
        )
    }
}

/** Host 保存的一条模型渠道：一处填 Key 和地址，交给能用的 Agent。 */
data class AgentModelChannel(
    val id: String,
    val name: String,
    val endpoints: Map<String, String> = emptyMap(),
    val models: List<String> = emptyList(),
    /** 渠道的模型槽位映射；服务商默认模型以 modelSlots.default 为准。 */
    val modelSlots: Map<String, String> = emptyMap(),
    val keyTail: String? = null,
    val uses: List<String> = emptyList(),
    val transport: String = "gateway",
    val note: String = "",
    /** 主机判断的协议兼容后端列表；为空时退回 uses/本地 bindings。 */
    val fits: List<String> = emptyList(),
    val hasKey: Boolean = true,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentModelChannel {
            val endpoints = LinkedHashMap<String, String>()
            json.obj("endpoints")?.let { obj -> obj.keys().forEach { key -> obj.str(key)?.let { endpoints[key] = it } } }
            val uses = ArrayList<String>()
            json.optJSONObject("uses")?.let { obj ->
                obj.keys().forEach { key -> if (obj.optBoolean(key, false) || obj.isNull(key)) uses += key }
            }
            json.optJSONArray("uses")?.let { array ->
                for (i in 0 until array.length()) {
                    val direct = array.optString(i).takeIf { it.isNotEmpty() && !it.startsWith("{") }
                    if (direct != null) uses += direct
                    else uses += array.optJSONObject(i)?.let { it.str("backend") ?: it.str("id") }.orEmpty()
                }
            }
            return AgentModelChannel(
                id = json.str("id").orEmpty(),
                name = json.str("name") ?: json.str("id").orEmpty(),
                endpoints = endpoints,
                models = json.strList("models"),
                modelSlots = LinkedHashMap<String, String>().also { slots ->
                    json.obj("modelSlots")?.let { obj -> obj.keys().forEach { key -> obj.str(key)?.let { slots[key] = it } } }
                },
                keyTail = json.str("keyTail"),
                uses = uses.distinct(),
                transport = json.str("transport") ?: "gateway",
                note = json.str("note").orEmpty(),
                fits = json.strList("fits"),
                hasKey = if (json.has("hasKey") && !json.isNull("hasKey")) json.optBoolean("hasKey", true) else !json.str("keyTail").isNullOrBlank(),
            )
        }
    }
}

data class AgentModelChannels(
    val channels: List<AgentModelChannel> = emptyList(),
    val gatewayRunning: Boolean = false,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentModelChannels = AgentModelChannels(
            channels = (json.optJSONArray("channels") ?: JSONArray()).objects().map(AgentModelChannel::fromJson),
            gatewayRunning = json.obj("gateway")?.optBoolean("running", false) ?: json.optBoolean("gatewayRunning", false),
        )
    }
}

data class AgentChannelTestResult(
    val ok: Boolean = false,
    val status: Int? = null,
    val latencyMs: Long? = null,
    val modelCount: Int? = null,
    val models: List<String> = emptyList(),
    val error: String? = null,
    val hint: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentChannelTestResult = AgentChannelTestResult(
            ok = json.optBoolean("ok", false),
            status = if (json.has("status") && !json.isNull("status")) json.optInt("status") else null,
            latencyMs = json.optLong("latencyMs", 0).takeIf { it > 0 },
            modelCount = if (json.has("modelCount") && !json.isNull("modelCount")) json.optInt("modelCount") else null,
            models = json.strList("models"),
            error = json.str("error"),
            hint = json.str("hint"),
        )
    }
}

/** 与 DSH 同一个 baseUrl、同一个 cookie 的外部 Agent HTTP 路由。 */
class AgentBackendsApi(private val client: DshClient) {
    suspend fun snapshot(lang: String = "zh", refresh: Boolean = false, only: List<String>? = null): AgentBackendsSnapshot {
        val query = LinkedHashMap<String, String>()
        query["lang"] = lang
        if (refresh) query["refresh"] = "1"
        if (only != null) query["only"] = JSONArray(only).toString()
        val response = client.connection.getText(AGENT_BACKENDS_PATH, query, 45_000L)
        return AgentBackendsSnapshot.fromJson(agentJson(AGENT_BACKENDS_PATH, response))
    }

    suspend fun sessions(backend: String, cwd: String? = null, lang: String = "zh"): List<AgentSessionSummary> {
        val query = LinkedHashMap<String, String>()
        query["backend"] = backend
        if (!cwd.isNullOrEmpty()) query["cwd"] = cwd
        query["lang"] = lang
        val response = client.connection.getText(AGENT_BACKENDS_SESSIONS_PATH, query, 45_000L)
        val json = agentJson(AGENT_BACKENDS_SESSIONS_PATH, response)
        return (json.optJSONArray("sessions") ?: JSONArray()).objects().map(AgentSessionSummary::fromJson)
    }

    suspend fun image(key: String, id: String): ByteArray =
        client.connection.getBytes(AGENT_BACKENDS_IMAGE_PATH, mapOf("key" to key, "id" to id), 60_000L)

    fun openChannel(scope: kotlinx.coroutines.CoroutineScope): AgentChannel = AgentChannel(client, scope)

    private fun agentJson(path: String, response: DshHttpResponse): JSONObject {
        val parsed = runCatching { JSONObject(response.body) }.getOrNull()
        if (response.statusCode == 200 && parsed != null) return parsed
        val error = parsed?.optJSONObject("error")
        val code = error?.str("code")
        val message = error?.str("message")
        if (response.statusCode == 404 && error == null) {
            throw DshRemoteException("agent-backends/unsupported", "This Host has no agent backends")
        }
        throw DshRemoteException(
            "agent-backends/${code ?: "http-${response.statusCode}"}",
            message ?: "$path answered ${response.statusCode}",
        )
    }
}
