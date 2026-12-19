package com.deskone.state

import android.content.Context
import androidx.core.content.edit
import com.deskone.core.model.ChatThread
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
        temp.writeText(data.toString())
        check(temp.renameTo(catalog)) { "无法更新模型能力" }
    }

    private val prefs = context.getSharedPreferences("session_choices", Context.MODE_PRIVATE)
    fun saveDefault(thread: ChatThread, option: String, value: String) {
        prefs.edit { putString(thread.backend.wire + "/" + option, value) }
    }

    fun default(thread: ChatThread, option: String) = prefs.getString(thread.backend.wire + "/" + option, null)

    private fun model(thread: ChatThread, caps: AgentSessionCapabilities) =
        thread.backend.wire + "/" + caps.model.orEmpty()

    fun remember(thread: ChatThread, caps: AgentSessionCapabilities) {
        val level = caps.validEffort(caps.effort) ?: return
        val key = model(thread, caps)
        prefs.edit {
            putString("default/$key", level)
            if (!thread.isDraft) putString("${thread.id}/$key", level)
        }
    }

    fun preferred(thread: ChatThread, caps: AgentSessionCapabilities): String? {
        val key = model(thread, caps)
        val own = prefs.getString("${thread.id}/$key", null)
        val fresh = thread.remoteSessionId == null && thread.messages.isEmpty()
        return caps.validEffort(own ?: if (fresh) prefs.getString("default/$key", null) else null)
    }
}
