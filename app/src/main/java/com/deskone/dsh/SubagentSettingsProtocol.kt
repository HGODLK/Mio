package com.deskone.dsh

import com.deskone.core.model.SubagentRuntimeConfig
import com.deskone.core.model.SubagentFeatureSupport
import org.json.JSONObject

/**
 * 子代理配置协议：/agent-backends/channel 的 `subagent-settings` op。
 * 不带 settings 读取主机当前配置与各后端真实支持能力；带 settings 时主机校验并持久化。
 * 旧主机不认识这个 op 会回 unknown-op，由调用方保留本机设置并给出提示。
 */
data class SubagentSettingsSnapshot(
    val config: SubagentRuntimeConfig = SubagentRuntimeConfig(),
    val capabilities: Map<String, SubagentFeatureSupport> = emptyMap(),
) {
    companion object {
        fun fromJson(json: JSONObject): SubagentSettingsSnapshot {
            val capabilities = LinkedHashMap<String, SubagentFeatureSupport>()
            val map = json.optJSONObject("capabilities")
            if (map != null) {
                val keys = map.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    capabilities[key] = SubagentFeatureSupport.fromJson(map.optJSONObject(key))
                }
            }
            return SubagentSettingsSnapshot(
                config = SubagentRuntimeConfig.fromJson(json.optJSONObject("settings")),
                capabilities = capabilities,
            )
        }
    }
}

suspend fun AgentChannel.fetchSubagentSettings(): SubagentSettingsSnapshot =
    SubagentSettingsSnapshot.fromJson(request("subagent-settings", JSONObject()) ?: JSONObject())

suspend fun AgentChannel.saveSubagentSettings(config: SubagentRuntimeConfig): SubagentSettingsSnapshot {
    val args = JSONObject().put("settings", config.normalized().toJson())
    return SubagentSettingsSnapshot.fromJson(request("subagent-settings", args, timeoutMs = 30_000L) ?: JSONObject())
}