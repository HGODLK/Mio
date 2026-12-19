package com.deskone.state

import android.content.Context
import android.content.SharedPreferences
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ModelSourceRef
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentSessionCapabilities
import java.io.File

/** 主机在缺少原生模式时会补入默认及跳过确认选项，不能把它们当作平台权限。 */
internal fun AgentSessionCapabilities.platformModes(): List<AgentOption> {
    if (browserKey != null) return modes
    val native = modes.filterNot { it.id == "bypassPermissions" && it.label == "Bypass permissions" && it.description == null }
    return if (!syntheticBypass && native.size < modes.size && native.singleOrNull() == AgentOption("default", "Default")) emptyList() else native
}

internal fun AgentSessionCapabilities.validEffort(value: String?): String? =
    value?.takeIf { id -> id.isNotBlank() && efforts.any { it.id == id } }

/**
 * 本地键值存储抽象：生产环境用 SharedPreferences；JVM 单测可换成临时目录或内存实现，
 * 不依赖 Android Context 就能验证偏好跨实例（模拟应用重启）仍然存在。
 */
internal interface ChoiceStore {
    fun read(key: String): String?
    /** value 为 null 表示删除该键。 */
    fun write(key: String, value: String?)
}

internal class SharedPreferencesChoiceStore(private val prefs: SharedPreferences) : ChoiceStore {
    override fun read(key: String): String? = prefs.getString(key, null)
    override fun write(key: String, value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }
}

/**
 * 新对话的模型/权限/推理默认值；按后端 + 来源（官方登录或服务商渠道）+ 模型隔离，
 * 避免同名模型或不同渠道互相覆盖，也不影响已有会话自己的设置。
 */
internal class SessionChoices internal constructor(
    private val store: ChoiceStore,
    private val catalog: File?,
    val drafts: DraftOptions,
) {
    /** 生产入口：沿用原来的两个 SharedPreferences 文件，旧数据无需迁移。 */
    constructor(context: Context) : this(
        SharedPreferencesChoiceStore(context.getSharedPreferences("session_choices", Context.MODE_PRIVATE)),
        File(context.filesDir, "runtime/rootfs/root/.deskone/agent-host/deskone-models.json"),
        DraftOptions(context),
    )

    /** 单测入口：同一套键与规则，落到调用方提供的存储（例如临时目录里的文件）。 */
    internal constructor(store: ChoiceStore) : this(store, null, DraftOptions(store))

    suspend fun exportProfiles(providers: List<ProviderRecord>) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val target = catalog ?: return@withContext
        val data = org.json.JSONObject()
        for (record in providers.filterNot { it.pending }) {
            val models = org.json.JSONArray()
            record.models.forEach { models.put(ProviderJson.modelToJson(it)) }
            data.put(record.id, models)
        }
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.parentFile?.mkdirs()
        temp.writeText(data.toString())
        check(temp.renameTo(target)) { "无法更新模型能力" }
    }

    private fun keyOf(backend: AgentBackend, source: ModelSourceRef?, option: String) =
        "${backend.wire}/$option/${source?.storageKey ?: "legacy"}"

    fun saveDefault(backend: AgentBackend, source: ModelSourceRef?, option: String, value: String) {
        store.write(keyOf(backend, source, option), value)
    }

    fun saveDefault(thread: ChatThread, option: String, value: String) =
        saveDefault(thread.backend, ModelSourceRef.fromThread(thread), option, value)

    fun default(backend: AgentBackend, source: ModelSourceRef?, option: String): String? {
        val scoped = store.read(keyOf(backend, source, option))
        if (scoped != null) return scoped
        // 旧版本没有来源维度；只在官方登录或旧会话沿用，避免把某个服务商的选择误套给另一个渠道。
        if (source == null || source.source == ModelSource.OFFICIAL_LOGIN) return store.read("${backend.wire}/$option")
        return null
    }

    fun default(thread: ChatThread, option: String) = default(thread.backend, ModelSourceRef.fromThread(thread), option)

    // ── 权限/审批偏好：键与模型默认值同为 backend/option/source，旧数据继续可读 ─────────

    /** 上次确认的权限模式；旧版本无来源维度的值由 default() 兼容官方登录或旧会话。 */
    fun savedMode(backend: AgentBackend, source: ModelSourceRef?): String? =
        ApprovalPreference.normalize(default(backend, source, "mode"))

    fun savedMode(thread: ChatThread): String? = savedMode(thread.backend, ModelSourceRef.fromThread(thread))

    /** 记录用户最后一次确认的权限模式（按后端 + 来源隔离，不影响已有会话自己的模式）。 */
    fun saveMode(thread: ChatThread, mode: String): Boolean {
        val value = ApprovalPreference.normalize(mode) ?: return false
        saveDefault(thread, "mode", value)
        return true
    }

    /** 新草稿的恢复计划：保存值仍被当前后端支持才下发，否则回退平台默认。 */
    fun modePlan(thread: ChatThread, modes: List<AgentOption>, current: String?): ModeRestorePlan =
        ApprovalPreference.plan(savedMode(thread), current, modes)

    /** 界面选择经后端确认（且非主机代确认）后，更新该后端 + 来源的偏好。 */
    fun rememberConfirmedMode(
        thread: ChatThread,
        requested: String?,
        actual: String?,
        modes: List<AgentOption>,
        synthetic: Boolean = false,
    ): Boolean {
        val confirmed = ApprovalPreference.confirmedSelection(requested, actual, modes, synthetic) ?: return false
        return saveMode(thread, confirmed)
    }

    /** 后端原生切换（如 /permission、CLI 设置变化）收到非合成 mode.changed 后，更新偏好。 */
    fun rememberNativeMode(
        thread: ChatThread,
        modeId: String?,
        modes: List<AgentOption>,
        synthetic: Boolean = false,
    ): Boolean {
        val confirmed = ApprovalPreference.confirmedNativeChange(modeId, modes, synthetic) ?: return false
        return saveMode(thread, confirmed)
    }

    private fun effortScope(thread: ChatThread, caps: AgentSessionCapabilities): String {
        val source = ModelSourceRef.fromThread(thread)?.storageKey ?: "legacy"
        return "${thread.backend.wire}/${source}/${caps.model.orEmpty()}"
    }

    private fun legacyEffortScope(thread: ChatThread, caps: AgentSessionCapabilities) =
        "${thread.backend.wire}/${caps.model.orEmpty()}"

    fun remember(thread: ChatThread, caps: AgentSessionCapabilities) {
        val level = caps.validEffort(caps.effort) ?: return
        val scope = effortScope(thread, caps)
        store.write("default/$scope", level)
        if (!thread.isDraft) store.write("${thread.id}/$scope", level)
    }

    fun preferred(thread: ChatThread, caps: AgentSessionCapabilities): String? {
        val scope = effortScope(thread, caps)
        val own = store.read("${thread.id}/$scope")
            ?: store.read("${thread.id}/${legacyEffortScope(thread, caps)}")
        val fresh = thread.isDraft
        val saved = own ?: if (fresh) {
            store.read("default/$scope")
                ?: takeIf { ModelSourceRef.fromThread(thread)?.source != ModelSource.PROVIDER }
                    ?.let { store.read("default/${legacyEffortScope(thread, caps)}") }
        } else null
        return caps.validEffort(saved)
    }
}
