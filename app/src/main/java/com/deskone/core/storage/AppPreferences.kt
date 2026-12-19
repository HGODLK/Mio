package com.deskone.core.storage

import android.content.Context
import com.deskone.core.model.AgentBackend

/** 非敏感设置与本地界面状态入口；模型密钥不在这里保存。 */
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

    fun lastThread(projectId: String) = prefs.getString("last_thread_$projectId", null)

    fun rememberThread(projectId: String, threadId: String) {
        prefs.edit().putString("last_thread_$projectId", threadId).apply()
    }

    var agentBackend: AgentBackend
        get() = prefs.getString(KEY_AGENT_BACKEND, null)
            ?.let { raw -> AgentBackend.entries.firstOrNull { it.name == raw } } ?: AgentBackend.NONE
        set(value) = prefs.edit().putString(KEY_AGENT_BACKEND, value.name).apply()

    /** 清理旧版模型渠道留下的偏好（渠道列表、选中的模型、每个渠道的思考强度）；其他设置保留。 */
    fun purgeLegacyModelChannel() {
        val stale = legacyModelPreferenceKeys(prefs.all.keys)
        if (stale.isEmpty()) return
        val editor = prefs.edit()
        stale.forEach { editor.remove(it) }
        editor.apply()
    }

    var selectedProjectId: String?
        get() = prefs.getString(KEY_PROJECT_ID, null)
        set(value) = prefs.edit().putString(KEY_PROJECT_ID, value).apply()

    var selectedThreadId: String?
        get() = prefs.getString(KEY_THREAD_ID, null)
        set(value) = prefs.edit().putString(KEY_THREAD_ID, value).apply()

    var dshModelKey: String?
        get() = prefs.getString(KEY_DSH_MODEL, null)
        set(value) = prefs.edit().putString(KEY_DSH_MODEL, value).apply()

    var dshEffort: String?
        get() = prefs.getString(KEY_DSH_EFFORT, null)
        set(value) = prefs.edit().putString(KEY_DSH_EFFORT, value).apply()

    var splitRatio: Float
        get() = prefs.getFloat(KEY_SPLIT_RATIO, 0.44f).coerceIn(0.32f, 0.62f)
        set(value) = prefs.edit().putFloat(KEY_SPLIT_RATIO, value.coerceIn(0.32f, 0.62f)).apply()

    /** 侧栏置顶的会话。 */
    var pinnedThreadIds: Set<String>
        get() = prefs.getStringSet(KEY_PINNED_THREADS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_PINNED_THREADS, value.toSet()).apply()

    var commitMessageDraft: String
        get() = prefs.getString(KEY_COMMIT_MESSAGE, "DeskOne 工作区更新") ?: "DeskOne 工作区更新"
        set(value) = prefs.edit().putString(KEY_COMMIT_MESSAGE, value).apply()

    private companion object {
        const val KEY_THEME_LIGHT = "theme_light"
        const val KEY_SAFETY_GATE = "safety_gate"
        const val KEY_AGENT_BACKEND = "agent_backend"
        const val KEY_PROJECT_ID = "selected_project"
        const val KEY_THREAD_ID = "selected_thread"
        const val KEY_SPLIT_RATIO = "split_ratio"
        const val KEY_DSH_MODEL = "dsh_model"
        const val KEY_DSH_EFFORT = "dsh_effort"
        const val KEY_COMMIT_MESSAGE = "commit_message"
        const val KEY_PINNED_THREADS = "pinned_threads"
    }
}

/** 旧版模型渠道在 deskone_settings 里留下的键；新版只从 DSH 读模型与凭据。 */
internal fun legacyModelPreferenceKeys(keys: Collection<String>): List<String> =
    keys.filter { it == "model_profiles" || it == "selected_model" || it.startsWith("effort_") }
