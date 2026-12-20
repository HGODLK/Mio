package com.mio.state

import com.mio.core.model.ModelLabels
import com.mio.core.model.NativeModelRouting
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

enum class ProviderProtocol(val wire: String, val label: String) {
    ANTHROPIC("anthropic", "Anthropic"),
    OPENAI_CHAT("openai", "OpenAI Chat"),
    OPENAI_RESPONSES("responses", "OpenAI Responses"),
    GEMINI("gemini", "Gemini");

    companion object {
        fun fromWire(wire: String?): ProviderProtocol = entries.firstOrNull { it.wire == wire } ?: OPENAI_CHAT
    }
}

data class ModelReasoningTier(val level: String, val apiValue: String = "")

data class ModelConfig(
    val id: String = "",
    val displayName: String = "",
    val contextWindow: String = "500000",
    val maxOutput: String = "128000",
    val supportsText: Boolean = true,
    val supportsImage: Boolean = false,
    val reasoningEnabled: Boolean = false,
    val tiers: List<ModelReasoningTier> = emptyList(),
)

data class ProviderDraft(
    val id: String? = null,
    val name: String = "",
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_CHAT,
    val baseUrl: String = "",
    /** 用户新输入的密钥；已有密钥编辑时默认留空，避免把真实 Key 回填到界面。 */
    val newKey: String = "",
    val keyTouched: Boolean = false,
    val keyRemoved: Boolean = false,
    val models: List<ModelConfig> = emptyList(),
    val bindings: Set<String> = emptySet(),
    val replaceId: String? = null,
)

data class ProviderRecord(
    val id: String,
    val name: String,
    val protocol: ProviderProtocol,
    val baseUrl: String,
    val models: List<ModelConfig>,
    val bindings: Set<String> = emptySet(),
    val keyTail: String? = null,
    val hasKey: Boolean = false,
    val pending: Boolean = false,
    val replaceId: String? = null,
    val available: Boolean = false,
    /** 仅暂存编辑使用：运行时恢复后以 channel-save 的 clearKey 清掉旧密钥。 */
    val clearKey: Boolean = false,
)

// 新建草稿没有 ID，不能让两个空 ID 命中已有记录。
internal fun ProviderDraft.editTarget(records: List<ProviderRecord>): ProviderRecord? {
    val target = id?.takeIf { it.isNotBlank() } ?: return null
    return records.firstOrNull { it.id == target }
        ?: records.singleOrNull { it.pending && it.replaceId == target }
}

object ProviderCatalog {
    const val TARGET_CLAUDE = "claude"
    const val TARGET_CODEX = "codex"
    const val TARGET_DSH = "acp:dsh"

    /** Agy 只支持账号登录，绝不提供外接服务商绑定入口。 */
    val bindableTargets: List<Pair<String, String>> = listOf(
        TARGET_CLAUDE to "Claude Code",
        TARGET_CODEX to "Codex",
        TARGET_DSH to "DSH",
    )

    val templates: Map<String, ProviderDraft> = linkedMapOf(
        "DeepSeek" to ProviderDraft(
            name = "DeepSeek", protocol = ProviderProtocol.ANTHROPIC, baseUrl = "https://api.deepseek.com/anthropic",
            models = listOf(
                ModelConfig(
                    id = "deepseek-flash", displayName = "DeepSeek Flash",
                    supportsText = true, supportsImage = true, reasoningEnabled = true,
                    // 模板只区分思考开/关；参数值可按实际接口修改，之后“恢复默认”回到这里。
                    tiers = listOf(ModelReasoningTier("off", "disabled"), ModelReasoningTier("high", "enabled")),
                ),
                ModelConfig(id = "deepseek-v4-pro", displayName = "DeepSeek V4 Pro", supportsText = true, supportsImage = false),
            ),
        ),
        "OpenAI" to ProviderDraft(
            name = "OpenAI", protocol = ProviderProtocol.OPENAI_RESPONSES, baseUrl = "https://api.openai.com/v1",
            models = listOf(ModelConfig("gpt-4.1", "GPT-4.1", supportsText = true, supportsImage = true)),
        ),
        "Anthropic" to ProviderDraft(
            name = "Anthropic", protocol = ProviderProtocol.ANTHROPIC, baseUrl = "https://api.anthropic.com",
            models = listOf(ModelConfig("claude-sonnet-4-5", "Claude Sonnet 4.5", supportsText = true, supportsImage = true)),
        ),
        "Gemini" to ProviderDraft(
            name = "Gemini", protocol = ProviderProtocol.GEMINI, baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            models = listOf(ModelConfig("gemini-2.5-pro", "Gemini 2.5 Pro", supportsText = true, supportsImage = true)),
        ),
    )

    val reasoningLevels = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")

    val standardTiers = listOf("off", "low", "medium", "high").map { ModelReasoningTier(it, it) }

    fun template(name: String): ProviderDraft? = templates[name]?.copy()
}

object ProviderValidator {
    private val keyPattern = Regex("""^[\x21-\x7e]+$""")

    /** 返回人类可读的首个校验错误；null 表示可以保存。 */
    fun validate(draft: ProviderDraft, existingNames: Map<String, String> = emptyMap(), hasStoredKey: Boolean = false): String? {
        val name = draft.name.trim()
        if (name.isEmpty()) return "请填写服务商名称"
        if (draft.name.length > 128) return "服务商名称不能超过 128 个字符"
        val duplicate = existingNames.entries.any { (id, other) -> id != draft.replaceId && id != draft.id && other.trim().equals(name, ignoreCase = true) }
        if (duplicate) return "已经有同名服务商"
        val url = normalizeBaseUrl(draft.baseUrl) ?: return "Base URL 格式不正确（需要 http/https，不含账号、query 或 fragment；公网 HTTP 不允许）"
        if (url.length > 2048) return "Base URL 太长"
        val hasNewKey = draft.keyTouched && draft.newKey.isNotEmpty()
        if (!hasStoredKey && !draft.keyRemoved && !hasNewKey) return "请填写 API 密钥"
        if (draft.keyRemoved && hasNewKey) return "删除旧密钥和填写新密钥不能同时进行"
        if (hasNewKey) {
            if (draft.newKey.isBlank()) return "API 密钥不能为空"
            if (draft.newKey.length > 8192) return "API 密钥过长"
            if (!keyPattern.matches(draft.newKey)) return "API 密钥只能是可见 ASCII 字符，不能包含空格或换行"
        }
        if (draft.models.isEmpty()) return "至少要有一个模型"
        val ids = HashSet<String>()
        draft.models.forEachIndexed { index, model ->
            val id = model.id.trim()
            val prefix = "第 ${index + 1} 个模型"
            if (id.isEmpty()) return "$prefix 缺少模型 ID"
            if (id.length > 256) return "$prefix 的模型 ID 过长"
            if (!ids.add(id)) return "模型 ID 重复：$id"
            if (model.displayName.length > 256) return "$prefix 的显示名过长"
            if (model.contextWindow.isNotBlank() && (model.contextWindow.toLongOrNull()?.takeIf { it > 0 } == null)) return "$id 的上下文窗口必须是正整数"
            if (model.maxOutput.isNotBlank() && (model.maxOutput.toLongOrNull()?.takeIf { it > 0 } == null)) return "$id 的最大输出必须是正整数"
            val context = model.contextWindow.toLongOrNull()
            val output = model.maxOutput.toLongOrNull()
            if (context != null && output != null && output > context) return "$id 的最大输出不能大于上下文窗口"
            if (!model.supportsText && !model.supportsImage) return "$id 至少选择文本或图片输入"
            if (model.reasoningEnabled) {
                if (model.tiers.isEmpty()) return "$id 已开启推理等级，至少要有一个档位"
                val levels = HashSet<String>()
                model.tiers.forEach { tier ->
                    if (tier.level !in ProviderCatalog.reasoningLevels) return "$id 有无效的推理档位"
                    if (!levels.add(tier.level)) return "$id 的推理档位重复：${tier.level}"
                    if (tier.apiValue.isBlank()) return "$id 的 ${tier.level} 档位缺少 API 参数值"
                    if (tier.apiValue.length > 256) return "$id 的 API 参数值过长"
                }
            }
        }
        if (draft.bindings.any { target -> ProviderCatalog.bindableTargets.none { it.first == target } }) return "包含不可绑定的 Agent"
        return null
    }

    /** 规范化并校验渠道地址；网关模式允许私网 HTTP，公网必须是 HTTPS。 */
    fun normalizeBaseUrl(raw: String): String? {
        val text = raw.trim().trimEnd('/')
        if (text.isEmpty() || text.length > 2048) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.isOpaque || uri.host.isNullOrBlank() || uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        if (scheme == "http" && !isPrivateHost(uri.host)) return null
        return text
    }

    private fun isPrivateHost(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).trim('[', ']')
        if (h == "localhost" || h.endsWith(".local") || h == "127.0.0.1" || h == "::1") return true
        val parts = h.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size == 4 && parts.all { it in 0..255 }) {
            return parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31) || parts[0] == 127
        }
        return false
    }

    fun modelIds(models: List<ModelConfig>): List<String> = models.map { it.id.trim() }.filter { it.isNotEmpty() }.distinct()

    fun selectedModels(current: List<ModelConfig>, selected: List<String>): List<ModelConfig> {
        val existing = current.associateBy { it.id.trim() }
        return selected.map(String::trim).filter(String::isNotEmpty).distinct().map { id ->
            existing[id] ?: ModelConfig(id = id, displayName = id)
        }
    }
}

/** 本地非敏感元数据与暂存描述（不含密钥）的 JSON 编解码。 */
object ProviderJson {
    fun modelToJson(m: ModelConfig): JSONObject = JSONObject()
        .put("id", m.id).put("displayName", m.displayName).put("contextWindow", m.contextWindow).put("maxOutput", m.maxOutput)
        .put("supportsText", m.supportsText).put("supportsImage", m.supportsImage).put("reasoningEnabled", m.reasoningEnabled)
        .put("tiers", JSONArray().apply { m.tiers.forEach { put(JSONObject().put("level", it.level).put("apiValue", it.apiValue)) } })

    fun modelFromJson(json: JSONObject): ModelConfig = ModelConfig(
        id = json.optString("id"), displayName = json.optString("displayName"), contextWindow = json.optString("contextWindow"),
        maxOutput = json.optString("maxOutput"), supportsText = json.optBoolean("supportsText", true), supportsImage = json.optBoolean("supportsImage", false),
        reasoningEnabled = json.optBoolean("reasoningEnabled", false),
        tiers = json.optJSONArray("tiers")?.let { array -> (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { ModelReasoningTier(it.optString("level"), it.optString("apiValue")) } } }.orEmpty(),
    )

    fun recordToJson(r: ProviderRecord): JSONObject = JSONObject().put("id", r.id).put("name", r.name).put("protocol", r.protocol.wire)
        .put("baseUrl", r.baseUrl).put("models", JSONArray().apply { r.models.forEach { put(modelToJson(it)) } })
        .put("bindings", JSONArray(r.bindings.sorted())).put("keyTail", r.keyTail ?: "").put("hasKey", r.hasKey).put("pending", r.pending)
        .put("replaceId", r.replaceId ?: "").put("available", r.available).put("clearKey", r.clearKey)

    fun recordFromJson(json: JSONObject): ProviderRecord = ProviderRecord(
        id = json.optString("id"), name = json.optString("name"), protocol = ProviderProtocol.fromWire(json.optString("protocol")),
        baseUrl = json.optString("baseUrl"),
        models = json.optJSONArray("models")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::modelFromJson) } }.orEmpty(),
        bindings = json.optJSONArray("bindings")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet() }.orEmpty(),
        keyTail = json.optString("keyTail").takeIf { it.isNotEmpty() }, hasKey = json.optBoolean("hasKey", false), pending = json.optBoolean("pending", false),
        replaceId = json.optString("replaceId").takeIf { it.isNotEmpty() }, available = json.optBoolean("available", false),
        clearKey = json.optBoolean("clearKey", false),
    )

    fun listFromJson(raw: String?): List<ProviderRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::recordFromJson) }
    }

    fun listToJson(records: Collection<ProviderRecord>): String = JSONArray().apply { records.forEach { put(recordToJson(it)) } }.toString()

    /** channel-save 参数（不含 clearKey/key 由调用方按暂存或输入决定）。 */
    fun channelSaveArgs(draft: ProviderDraft, key: String?, replaceId: String?): JSONObject {
        val protocol = draft.protocol.wire
        val base = ProviderValidator.normalizeBaseUrl(draft.baseUrl) ?: draft.baseUrl.trim().trimEnd('/')
        val ids = ProviderValidator.modelIds(draft.models)
        val slots = if (draft.bindings.contains(ProviderCatalog.TARGET_CLAUDE) && draft.protocol == ProviderProtocol.ANTHROPIC) {
            JSONObject().apply { NativeModelRouting.claudeSlotMap(ids).forEach { (slot, model) -> put(slot, model) } }
        } else JSONObject().put("default", ids.firstOrNull().orEmpty())
        val args = JSONObject().put("name", draft.name.trim()).put("endpoints", JSONObject().put(protocol, base))
            .put("models", JSONArray(ids)).put("transport", "gateway").put("modelSlots", slots)
        if (!replaceId.isNullOrEmpty()) args.put("channelId", replaceId)
        if (key != null) args.put("key", key)
        if (draft.keyRemoved && key == null) args.put("clearKey", true)
        return args
    }
}

/** 纯逻辑视觉判断：本地模型配置 > 已登录官方账号默认 > 会话能力兜底。 */
object VisualPolicy {
    private val officialProtocols = setOf(ProviderProtocol.ANTHROPIC, ProviderProtocol.OPENAI_CHAT, ProviderProtocol.OPENAI_RESPONSES, ProviderProtocol.GEMINI)

    fun modelOptions(record: ProviderRecord?, session: List<com.mio.dsh.AgentOption>) =
        record?.models?.takeIf { it.isNotEmpty() }?.map {
            val id = it.id.trim()
            val label = it.displayName.trim().ifBlank { id }
            com.mio.dsh.AgentOption(id, label, id.takeUnless { it == label })
        } ?: session

    fun supportsImages(record: ProviderRecord?, currentModelId: String?, loggedInAccount: Boolean, sessionImages: Boolean?): Boolean {
        val current = ModelLabels.extractModelId(currentModelId.orEmpty())
        if (record != null && record.hasKey && !record.pending) {
            val model = record.models.firstOrNull { it.id.trim() == current } ?: record.models.firstOrNull()
            if (model != null) return model.supportsImage
        }
        if (loggedInAccount && record == null) return true
        if (loggedInAccount && record != null && record.protocol in officialProtocols && record.keyTail == null) return true
        return sessionImages == true
    }

    fun reasoningLevels(record: ProviderRecord?, currentModelId: String?, sessionLevels: List<String>): List<String> {
        val current = ModelLabels.extractModelId(currentModelId.orEmpty())
        val model = record?.models?.firstOrNull { it.id.trim() == current }
        if (model != null) return if (model.reasoningEnabled) model.tiers.map { it.level }.distinct() else emptyList()
        return sessionLevels
    }
}

/** 暂存与自动推送的纯逻辑：AndroidKeyStore 只通过 SecretVault 接口参与，可直接用内存实现做单测。 */
object PendingProviderSync {
    fun secretId(recordId: String): String = "pending_provider_key_$recordId"

    /** 写入后读回校验，只有确实能解密才认为暂存成功。 */
    fun stageKey(vault: com.mio.core.storage.SecretVault, recordId: String, key: String?): Boolean {
        if (key == null) return true
        val id = secretId(recordId)
        vault.put(id, key)
        return vault.get(id) == key
    }

    /** 构造 channel-save、调用发送函数，成功才返回服务器 ID；失败由调用方保留暂存。 */
    suspend fun push(
        record: ProviderRecord,
        key: String?,
        vault: com.mio.core.storage.SecretVault,
        save: suspend (JSONObject) -> JSONObject,
        onSaved: (String, JSONObject) -> Unit = { _, _ -> },
        onDelivered: () -> Unit = { vault.remove(secretId(record.id)) },
    ): Result<String> {
        val draft = ProviderDraft(
            id = record.id, name = record.name, protocol = record.protocol, baseUrl = record.baseUrl,
            models = record.models, bindings = record.bindings, keyTouched = key != null, keyRemoved = record.clearKey,
            replaceId = record.replaceId,
        )
        val args = ProviderJson.channelSaveArgs(draft, key, record.replaceId)
        return runCatching {
            val result = save(args)
            val saved = result.optJSONObject("channel") ?: result
            val serverId = saved.optString("id").takeIf { it.isNotBlank() } ?: error("channel-save 没有返回服务商 ID")
            onSaved(serverId, saved)
            // 只有主机明确保存成功后才删除本地暂存密钥。
            onDelivered()
            serverId
        }
    }
}
