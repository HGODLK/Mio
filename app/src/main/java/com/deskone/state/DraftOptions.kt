package com.deskone.state

import android.content.Context
import androidx.core.content.edit
import com.deskone.core.model.*
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentSessionCapabilities
import org.json.JSONArray
import org.json.JSONObject

/** 草稿不创建远端会话，只复用同一后端和渠道最近一次返回的选项。 */
internal class DraftOptions(context: Context) {
    private val cache = context.getSharedPreferences("composer_capabilities", Context.MODE_PRIVATE)
    private fun key(thread: ChatThread, provider: ProviderRecord?) = thread.backend.wire + "/" + (provider?.id ?: "account")

    fun store(thread: ChatThread, provider: ProviderRecord?, caps: AgentSessionCapabilities) {
        fun options(items: List<AgentOption>) = JSONArray().apply {
            items.forEach { put(JSONObject().put("id",it.id).put("label",it.label)) }
        }
        val data = JSONObject().put("model", caps.model).put("mode", caps.mode).put("effort", caps.effort)
            .put("models", options(caps.models)).put("modes", options(caps.platformModes())).put("efforts", options(caps.efforts))
        cache.edit { putString(key(thread,provider), data.toString()) }
    }

    fun preview(thread: ChatThread, provider: ProviderRecord?, choices: SessionChoices): AgentSessionCapabilities {
        val data = JSONObject(cache.getString(key(thread,provider), "{}") ?: "{}")
        fun options(name: String): List<AgentOption> {
            val items = data.optJSONArray(name) ?: return emptyList()
            return List(items.length()) { AgentOption.fromJson(items.getJSONObject(it)) }
        }
        val models = VisualPolicy.modelOptions(provider, options("models"))
        val ids = models.map { it.id }
        val model = listOfNotNull(choices.default(thread,"model"), data.optString("model")).firstOrNull {
            it.isNotBlank() && (it in ids || thread.backend == AgentBackend.CLAUDE_CODE && provider != null && it in NativeModelRouting.claudeSlots)
        } ?: models.firstOrNull()?.id
        val modes = options("modes").ifEmpty {
            if (thread.backend == AgentBackend.DSH) listOf(AgentOption("read-only","仅可查看"),
                AgentOption("workspace-write","工作区内修改"), AgentOption("danger-full-access","完全权限")) else emptyList()
        }
        val mode = choices.default(thread,"mode")?.takeIf { id -> modes.any { it.id == id } }
            ?: data.optString("mode").takeIf { it.isNotBlank() }
        val config = provider?.models?.find { it.id.trim() == model }
        val efforts = if (thread.backend == AgentBackend.DSH && config != null)
            config.tiers.filter { config.reasoningEnabled }.map { AgentOption(it.level, effortTitle(it.level)) }
            else options("efforts").takeIf { model == data.optString("model") }.orEmpty()
        val caps = AgentSessionCapabilities(model=model,models=models,modes=modes,mode=mode,efforts=efforts)
        return caps.copy(effort = choices.preferred(thread,caps) ?: caps.validEffort(data.optString("effort")))
    }
}
