package com.deskone.core.model

import org.json.JSONObject

/** Claude Code / Codex 各自独立的模型来源：官方账号登录或用户配置的服务商。 */
enum class ModelSource(val wire: String, val label: String) {
    OFFICIAL_LOGIN("official", "官方登录"),
    PROVIDER("provider", "服务商");

    companion object {
        fun fromWire(raw: String?): ModelSource? = entries.firstOrNull { it.wire == raw }
    }
}

/** 一次会话实际绑定的来源；服务商模式必须带渠道 ID，避免同名模型混用。 */
data class ModelSourceRef(
    val source: ModelSource,
    val channelId: String? = null,
    val channelName: String? = null,
) {
    val storageKey: String get() = when (source) {
        ModelSource.OFFICIAL_LOGIN -> "official"
        ModelSource.PROVIDER -> "provider-${channelId.orEmpty()}"
    }

    fun toJson(): JSONObject = JSONObject().put("kind", source.wire).apply {
        if (source == ModelSource.PROVIDER) {
            if (!channelId.isNullOrBlank()) put("channelId", channelId)
            if (!channelName.isNullOrBlank()) put("channelName", channelName)
        }
    }

    companion object {
        fun fromThread(thread: ChatThread): ModelSourceRef? {
            val source = thread.modelSource ?: return null
            return ModelSourceRef(source, thread.modelChannelId, thread.modelChannelName)
        }

        fun fromJson(json: JSONObject?): ModelSourceRef? {
            val data = json ?: return null
            val kind = ModelSource.fromWire(data.optString("kind")) ?: return null
            val channelId = data.optString("channelId").takeIf { it.isNotBlank() && it != "null" }
            if (kind == ModelSource.PROVIDER && channelId == null) return null
            return ModelSourceRef(kind, channelId, data.optString("channelName").takeIf { it.isNotBlank() && it != "null" })
        }
    }
}
