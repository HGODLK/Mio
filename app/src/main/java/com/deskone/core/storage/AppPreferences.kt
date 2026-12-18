package com.deskone.core.storage

import android.content.Context
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ModelProfile
import com.deskone.core.model.ModelProvider
import com.deskone.core.model.RuntimeMode
import com.deskone.core.model.defaultModelProfiles
import org.json.JSONArray
import org.json.JSONObject

/** 非敏感设置、渠道元数据与本地状态入口。 */
class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("deskone_settings", Context.MODE_PRIVATE)

    var themeLight: Boolean?
        get() = if (prefs.contains(KEY_THEME_LIGHT)) prefs.getBoolean(KEY_THEME_LIGHT, false) else null
        set(value) {
            if (value == null) prefs.edit().remove(KEY_THEME_LIGHT).apply()
            else prefs.edit().putBoolean(KEY_THEME_LIGHT, value).apply()
        }

    var safetyGateEnabled: Boolean
        get() = prefs.getBoolean(KEY_SAFETY_GATE, true)
        set(value) = prefs.edit().putBoolean(KEY_SAFETY_GATE, value).apply()

    var runtimeMode: RuntimeMode
        get() = prefs.getString(KEY_RUNTIME_MODE, null)
            ?.let { raw -> RuntimeMode.entries.firstOrNull { it.name == raw } } ?: RuntimeMode.DIRECT_LAUNCH
        set(value) = prefs.edit().putString(KEY_RUNTIME_MODE, value.name).apply()

    var agentBackend: AgentBackend
        get() = prefs.getString(KEY_AGENT_BACKEND, null)
            ?.let { raw -> AgentBackend.entries.firstOrNull { it.name == raw } } ?: AgentBackend.DSH
        set(value) = prefs.edit().putString(KEY_AGENT_BACKEND, value.name).apply()

    var selectedProjectId: String?
        get() = prefs.getString(KEY_PROJECT_ID, null)
        set(value) = prefs.edit().putString(KEY_PROJECT_ID, value).apply()

    var selectedThreadId: String?
        get() = prefs.getString(KEY_THREAD_ID, null)
        set(value) = prefs.edit().putString(KEY_THREAD_ID, value).apply()

    var selectedModelId: String
        get() = prefs.getString(KEY_MODEL_ID, null) ?: "dsh-local"
        set(value) = prefs.edit().putString(KEY_MODEL_ID, value).apply()

    var splitRatio: Float
        get() = prefs.getFloat(KEY_SPLIT_RATIO, 0.44f).coerceIn(0.32f, 0.62f)
        set(value) = prefs.edit().putFloat(KEY_SPLIT_RATIO, value.coerceIn(0.32f, 0.62f)).apply()

    fun effortFor(profileId: String): String? = prefs.getString("effort_$profileId", null)

    fun setEffort(profileId: String, level: String) {
        prefs.edit().putString("effort_$profileId", level).apply()
    }

    var importedArchiveName: String?
        get() = prefs.getString(KEY_IMPORT_NAME, null)
        set(value) = prefs.edit().putString(KEY_IMPORT_NAME, value).apply()

    var importedArchivePath: String?
        get() = prefs.getString(KEY_IMPORT_PATH, null)
        set(value) = prefs.edit().putString(KEY_IMPORT_PATH, value).apply()

    var importedArchiveBytes: Long
        get() = prefs.getLong(KEY_IMPORT_BYTES, 0L)
        set(value) = prefs.edit().putLong(KEY_IMPORT_BYTES, value).apply()

    var importedArchiveSha256: String?
        get() = prefs.getString(KEY_IMPORT_SHA, null)
        set(value) = prefs.edit().putString(KEY_IMPORT_SHA, value).apply()

    var rootfsDirectory: String?
        get() = prefs.getString(KEY_ROOTFS_DIR, null)
        set(value) = prefs.edit().putString(KEY_ROOTFS_DIR, value).apply()

    var commitMessageDraft: String
        get() = prefs.getString(KEY_COMMIT_MESSAGE, "DeskOne 工作区更新") ?: "DeskOne 工作区更新"
        set(value) = prefs.edit().putString(KEY_COMMIT_MESSAGE, value).apply()

    fun loadProfiles(): List<ModelProfile> {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw.isNullOrBlank()) return defaultModelProfiles()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index -> profileFromJson(array.getJSONObject(index)) }
        }.getOrElse { defaultModelProfiles() }.ifEmpty { defaultModelProfiles() }
    }

    fun saveProfiles(profiles: List<ModelProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(profileToJson(it)) }
        prefs.edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    private fun profileToJson(p: ModelProfile) = JSONObject()
        .put("id", p.id)
        .put("name", p.name)
        .put("modelId", p.modelId)
        .put("provider", p.provider.name)
        .put("baseUrl", p.baseUrl)
        .put("contextWindow", p.contextWindow)
        .put("reasoningLevels", JSONArray(p.reasoningLevels))
        .put("hasApiKey", p.hasApiKey)

    private fun profileFromJson(json: JSONObject): ModelProfile {
        val levelsJson = json.optJSONArray("reasoningLevels")
        val levels = if (levelsJson == null) emptyList() else List(levelsJson.length()) { levelsJson.optString(it) }.filter { it.isNotBlank() }
        return ModelProfile(
            id = json.optString("id"),
            name = json.optString("name"),
            modelId = json.optString("modelId"),
            provider = runCatching { ModelProvider.valueOf(json.optString("provider")) }.getOrDefault(ModelProvider.DSH),
            baseUrl = json.optString("baseUrl"),
            contextWindow = json.optInt("contextWindow", 128_000),
            reasoningLevels = levels.ifEmpty { listOf("low", "high", "max") },
            hasApiKey = json.optBoolean("hasApiKey", false),
        )
    }

    private companion object {
        const val KEY_THEME_LIGHT = "theme_light"
        const val KEY_SAFETY_GATE = "safety_gate"
        const val KEY_RUNTIME_MODE = "runtime_mode"
        const val KEY_AGENT_BACKEND = "agent_backend"
        const val KEY_PROJECT_ID = "selected_project"
        const val KEY_THREAD_ID = "selected_thread"
        const val KEY_MODEL_ID = "selected_model"
        const val KEY_SPLIT_RATIO = "split_ratio"
        const val KEY_PROFILES = "model_profiles"
        const val KEY_IMPORT_NAME = "runtime_import_name"
        const val KEY_IMPORT_PATH = "runtime_import_path"
        const val KEY_IMPORT_BYTES = "runtime_import_bytes"
        const val KEY_IMPORT_SHA = "runtime_import_sha"
        const val KEY_ROOTFS_DIR = "runtime_rootfs_dir"
        const val KEY_COMMIT_MESSAGE = "commit_message"
    }
}