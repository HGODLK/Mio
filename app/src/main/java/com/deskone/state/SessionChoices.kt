package com.deskone.state

import android.content.Context
import androidx.core.content.edit
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ModelSourceRef
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentSessionCapabilities

/** 主机在缺少原生模式时会补入默认及跳过确认选项，不能把它们当作平台权限。 */
internal fun AgentSessionCapabilities.platformModes(): List<AgentOption> {
    if (browserKey != null) return modes
    val native = modes.filterNot { it.id == "bypassPermissions" && it.label == "Bypass permissions" && it.description == null }
    return if (!syntheticBypass && native.size < modes.size && native.singleOrNull() == AgentOption("default", "Default")) emptyList() else native
}

internal fun AgentSessionCapabilities.validEffort(value: String?): String? =
    value?.takeIf { id -> id.isNotBlank() && efforts.any { it.id == id } }

/**
 * 新对话的模型/权限/推理默认值；按后端 + 来源（官方登录或服务商渠道）+ 模型隔离，
 * 避免同名模型或不同渠道互相覆盖，也不影响已有会话自己的设置。
 */
internal class SessionChoices(context: Context) {
    val drafts = DraftOptions(context)
    private val catalog = java.io.File(context.filesDir, "runtime/rootfs/root/.deskone/agent-host/deskone-models.json")

    suspend fun exportProfiles(providers: List<ProviderRecord>) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val data = org.json.JSONObject()
        for (record in providers.filterNot { it.pending }) {
            val models = org.json.JSONArray()
            record.models.forEach { models.put(ProviderJson.modelToJson(it)) }
            data.put(record.id, models)
        }
        val temp = java.io.File(catalog.parentFile, catalog.name + ".tmp")
        temp.parentFile?.mkdirs()
        temp.writeText(data.toString())
        check(temp.renameTo(catalog)) { "无法更新模型能力" }
    }

    private val prefs = context.getSharedPreferences("session_choices", Context.MODE_PRIVATE)

    private fun keyOf(backend: AgentBackend, source: ModelSourceRef?, option: String) =
        "${backend.wire}/$option/${source?.storageKey ?: "legacy"}"

    fun saveDefault(backend: AgentBackend, source: ModelSourceRef?, option: String, value: String) {
        prefs.edit { putString(keyOf(backend, source, option), value) }
    }

    fun saveDefault(thread: ChatThread, option: String, value: String) =
        saveDefault(thread.backend, ModelSourceRef.fromThread(thread), option, value)

    fun default(backend: AgentBackend, source: ModelSourceRef?, option: String): String? {
        val scoped = prefs.getString(keyOf(backend, source, option), null)
        if (scoped != null) return scoped
        // 旧版本没有来源维度；只在官方登录或旧会话沿用，避免把某个服务商的选择误套给另一个渠道。
        if (source == null || source.source == ModelSource.OFFICIAL_LOGIN) return prefs.getString("${backend.wire}/$option", null)
        return null
    }

    fun default(thread: ChatThread, option: String) = default(thread.backend, ModelSourceRef.fromThread(thread), option)

    private fun effortScope(thread: ChatThread, caps: AgentSessionCapabilities): String {
        val source = ModelSourceRef.fromThread(thread)?.storageKey ?: "legacy"
        return "${thread.backend.wire}/${source}/${caps.model.orEmpty()}"
    }

    private fun legacyEffortScope(thread: ChatThread, caps: AgentSessionCapabilities) =
        "${thread.backend.wire}/${caps.model.orEmpty()}"

    fun remember(thread: ChatThread, caps: AgentSessionCapabilities) {
        val level = caps.validEffort(caps.effort) ?: return
        val scope = effortScope(thread, caps)
        prefs.edit {
            putString("default/$scope", level)
            if (!thread.isDraft) putString("${thread.id}/$scope", level)
        }
    }

    fun preferred(thread: ChatThread, caps: AgentSessionCapabilities): String? {
        val scope = effortScope(thread, caps)
        val own = prefs.getString("${thread.id}/$scope", null)
            ?: prefs.getString("${thread.id}/${legacyEffortScope(thread, caps)}", null)
        val fresh = thread.isDraft
        val saved = own ?: if (fresh) {
            prefs.getString("default/$scope", null)
                ?: takeIf { ModelSourceRef.fromThread(thread)?.source != ModelSource.PROVIDER }
                    ?.let { prefs.getString("default/${legacyEffortScope(thread, caps)}", null) }
        } else null
        return caps.validEffort(saved)
    }
}