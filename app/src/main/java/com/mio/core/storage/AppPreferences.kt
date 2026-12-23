package com.mio.core.storage

import android.content.Context
import com.mio.core.model.AgentBackend
import com.mio.core.model.AgentFileAccessMode
import com.mio.core.model.PromptInjectionSettings
import com.mio.core.model.UiScalePolicy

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

    internal var removedSessionKeys: Set<String>
        get() = prefs.getStringSet("removed_session_keys", emptySet()).orEmpty().toSet()
        set(value) { prefs.edit().putStringSet("removed_session_keys", value).apply() }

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

    /** 每次重新开启布局记忆时加一；代次不同的旧布局不自动套用。 */
    var layoutEpoch: Int
        get() = prefs.getInt("layout_epoch", 0)
        set(value) = prefs.edit().putInt("layout_epoch", value).apply()

    var splitRatio: Float
        get() = prefs.getFloat(KEY_SPLIT_RATIO, 0.44f).coerceIn(SPLIT_RATIO_MIN, SPLIT_RATIO_MAX)
        set(value) = prefs.edit().putFloat(KEY_SPLIT_RATIO, value.coerceIn(SPLIT_RATIO_MIN, SPLIT_RATIO_MAX)).apply()

    /** 上下分栏比例：与左右比例同样支持 1/3、1/2、2/3 吸附与持久化。 */
    var rowSplitRatio: Float
        get() = prefs.getFloat(KEY_ROW_SPLIT_RATIO, 0.5f).coerceIn(SPLIT_RATIO_MIN, SPLIT_RATIO_MAX)
        set(value) = prefs.edit().putFloat(KEY_ROW_SPLIT_RATIO, value.coerceIn(SPLIT_RATIO_MIN, SPLIT_RATIO_MAX)).apply()

    /**
     * 工作区展示状态（`workspace.<id>.collapsed`、`workspace.<id>.expandedBatches`；
     * 兼容只读旧版 `workspace.<id>.showAllThreads`）相关的全部键值。
     * 由 WorkspacePresentationController 负责解析与写回，这里只做键值存取。
     */
    fun workspacePresentationEntries(): Map<String, Any?> =
        prefs.all.filterKeys { it.startsWith(WORKSPACE_PRESENTATION_PREFIX) }

    fun putWorkspaceBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    fun putWorkspaceInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    /** 写入每工作区独立工作台记忆 JSON（`workspace.<id>.workbench`）。 */
    fun putWorkspaceString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun removeWorkspaceKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val editor = prefs.edit()
        keys.forEach { editor.remove(it) }
        editor.apply()
    }

    /** 侧栏置顶的会话。 */
    var pinnedThreadIds: Set<String>
        get() = prefs.getStringSet(KEY_PINNED_THREADS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_PINNED_THREADS, value.toSet()).apply()

    var commitMessageDraft: String
        get() = prefs.getString(KEY_COMMIT_MESSAGE, "Mio 工作区更新") ?: "Mio 工作区更新"
        set(value) = prefs.edit().putString(KEY_COMMIT_MESSAGE, value).apply()

    /** Agent 文件读取范围；非法或缺失值回退到最保守的仅工作区。 */
    var agentFileAccessMode: AgentFileAccessMode
        get() = prefs.getString(KEY_FILE_ACCESS_MODE, null)
            ?.let { raw -> AgentFileAccessMode.entries.firstOrNull { it.name == raw } }
            ?: AgentFileAccessMode.WORKSPACE_ONLY
        set(value) = prefs.edit().putString(KEY_FILE_ACCESS_MODE, value.name).apply()

    /** 全局文件白名单（JSON）；控制器负责解析和 Materialize，这里只做字符串存取。 */
    var selectedFilesJson: String
        get() = prefs.getString(KEY_SELECTED_FILES, "[]") ?: "[]"
        set(value) = prefs.edit().putString(KEY_SELECTED_FILES, value).apply()

    /** 提示词注入：逐轮前置文本为空或关闭时不注入。 */
    var promptInjection: PromptInjectionSettings
        get() = PromptInjectionSettings(
            perTurnEnabled = prefs.getBoolean(KEY_PROMPT_PER_TURN_ENABLED, false),
            perTurnText = prefs.getString(KEY_PROMPT_PER_TURN_TEXT, "").orEmpty(),
            nativeEnabled = prefs.getBoolean(KEY_PROMPT_NATIVE_ENABLED, false),
            nativeText = prefs.getString(KEY_PROMPT_NATIVE_TEXT, "").orEmpty(),
        )
        set(value) {
            prefs.edit()
                .putBoolean(KEY_PROMPT_PER_TURN_ENABLED, value.perTurnEnabled)
                .putString(KEY_PROMPT_PER_TURN_TEXT, value.perTurnText)
                .putBoolean(KEY_PROMPT_NATIVE_ENABLED, value.nativeEnabled)
                .putString(KEY_PROMPT_NATIVE_TEXT, value.nativeText)
                .apply()
        }

    /** 整体界面缩放档位（80–130，步长 10），默认 100。 */
    var uiScalePercent: Int
        get() = UiScalePolicy.clamp(prefs.getInt(KEY_UI_SCALE_PERCENT, UiScalePolicy.DEFAULT_PERCENT))
        set(value) = prefs.edit().putInt(KEY_UI_SCALE_PERCENT, UiScalePolicy.clamp(value)).apply()

    private companion object {
        const val KEY_THEME_LIGHT = "theme_light"
        const val KEY_SAFETY_GATE = "safety_gate"
        const val KEY_AGENT_BACKEND = "agent_backend"
        const val KEY_PROJECT_ID = "selected_project"
        const val KEY_THREAD_ID = "selected_thread"
        const val KEY_SPLIT_RATIO = "split_ratio"
        const val KEY_ROW_SPLIT_RATIO = "row_split_ratio"
        const val KEY_DSH_MODEL = "dsh_model"
        const val KEY_DSH_EFFORT = "dsh_effort"
        const val KEY_COMMIT_MESSAGE = "commit_message"
        const val KEY_PINNED_THREADS = "pinned_threads"
        const val KEY_FILE_ACCESS_MODE = "agent_file_access_mode"
        const val KEY_SELECTED_FILES = "agent_selected_files"
        const val KEY_PROMPT_PER_TURN_ENABLED = "prompt_per_turn_enabled"
        const val KEY_PROMPT_PER_TURN_TEXT = "prompt_per_turn_text"
        const val KEY_PROMPT_NATIVE_ENABLED = "prompt_native_enabled"
        const val KEY_PROMPT_NATIVE_TEXT = "prompt_native_text"
        const val KEY_UI_SCALE_PERCENT = "ui_scale_percent"
        const val SPLIT_RATIO_MIN = 0.2f
        const val SPLIT_RATIO_MAX = 0.8f
        const val WORKSPACE_PRESENTATION_PREFIX = "workspace."
    }
}

/** 旧版模型渠道在 deskone_settings 里留下的键；新版只从 DSH 读模型与凭据。 */
internal fun legacyModelPreferenceKeys(keys: Collection<String>): List<String> =
    keys.filter { it == "model_profiles" || it == "selected_model" || it.startsWith("effort_") }
