package com.mio.state.permission

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 应用内会询问用户的能力。串口读写与 USB 全接口分开，避免一次串口允许被扩大。 */
enum class PermissionKind(val title: String, val note: String, val device: Boolean = false) {
    AGENT("Agent 操作", "执行命令、写入文件等由 Agent 发起的工具审批"),
    BROWSER("浏览器操作", "读取、截图、点击和输入当前网页"),
    MCP("MCP 工具", "调用已启用的 MCP 服务器"),
    SERIAL("串口读写", "容器读写已连接的串口", device = true),
    USB("USB 全接口", "容器直接访问设备的全部接口，可刷机或擦除", device = true),
    BLUETOOTH("蓝牙", "容器读写已连接的蓝牙设备", device = true),
}

enum class PermissionChoice(val label: String) {
    FOLLOW("跟随全局"), ASK("每次询问"), ALWAYS("从不询问"),
}

/** 本会话授权：按工作区、会话、能力隔离，设备能力再绑定目标。 */
data class SessionGrant(
    val workspace: String,
    val thread: String,
    val kind: PermissionKind,
    val target: String = "",
)

/** 一次请求的身份。设备请求缺少目标时不能使用任何长期授权。 */
data class PermissionSubject(
    val workspace: String,
    val thread: String,
    val kind: PermissionKind,
    val target: String = "",
    /** 可跨重插识别的设备身份，默认与目标相同。 */
    val identity: String = target,
) {
    val grant get() = SessionGrant(workspace, thread, kind, if (kind.device) target else "")
}

data class PermissionSnapshot(
    val global: PermissionChoice = PermissionChoice.ASK,
    val kinds: Map<PermissionKind, PermissionChoice> = emptyMap(),
    val grants: Set<SessionGrant> = emptySet(),
    /** 记住信任的设备：能力加稳定身份 → 显示名称。 */
    val trusted: Map<TrustedDevice, String> = emptyMap(),
) {
    fun choice(kind: PermissionKind) = kinds[kind] ?: PermissionChoice.FOLLOW

    /** 分项明确选择优先于全局。 */
    fun effective(kind: PermissionKind): PermissionChoice =
        choice(kind).takeIf { it != PermissionChoice.FOLLOW } ?: global

    fun allows(subject: PermissionSubject): Boolean {
        if (effective(subject.kind) == PermissionChoice.ALWAYS) return true
        if (subject.kind.device && subject.target.isEmpty()) return false
        return subject.grant in grants || TrustedDevice(subject.kind, subject.identity) in trusted
    }
}

data class TrustedDevice(val kind: PermissionKind, val identity: String)

/** 所有应用内授权的唯一决策处。会话授权只在内存里，策略与设备信任持久化。 */
class PermissionCenter(private val store: Store) {
    interface Store {
        fun read(key: String): String?
        fun write(key: String, value: String?)
    }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<PermissionSnapshot> = _state.asStateFlow()

    fun allows(subject: PermissionSubject) = _state.value.allows(subject)

    fun setGlobal(choice: PermissionChoice) {
        val next = if (choice == PermissionChoice.ALWAYS) choice else PermissionChoice.ASK
        _state.update { it.copy(global = next) }
        store.write(GLOBAL, next.name)
    }

    fun setChoice(kind: PermissionKind, choice: PermissionChoice) {
        _state.update { it.copy(kinds = it.kinds + (kind to choice)) }
        store.write(kind.name, choice.name.takeIf { choice != PermissionChoice.FOLLOW })
    }

    fun grant(subject: PermissionSubject) {
        if (subject.kind.device && subject.target.isEmpty()) return
        _state.update { it.copy(grants = it.grants + subject.grant) }
    }

    fun revoke(grant: SessionGrant) = _state.update { it.copy(grants = it.grants - grant) }

    /** 用户拒绝或接管后调用：同一会话的同类临时授权立即失效。 */
    fun revoke(thread: String, kind: PermissionKind) = _state.update { state ->
        state.copy(grants = state.grants.filterNotTo(HashSet()) { it.thread == thread && it.kind == kind })
    }

    /** 会话结束、归档或删除后清理临时授权。 */
    fun forgetThread(thread: String) = _state.update { state ->
        state.copy(grants = state.grants.filterNotTo(HashSet()) { it.thread == thread })
    }

    fun trust(kind: PermissionKind, identity: String, label: String) {
        if (!kind.device || identity.isEmpty()) return
        _state.update { it.copy(trusted = it.trusted + (TrustedDevice(kind, identity) to label)) }
        saveTrusted()
    }

    fun distrust(device: TrustedDevice) {
        _state.update { it.copy(trusted = it.trusted - device) }
        saveTrusted()
    }

    fun reset() {
        _state.value = PermissionSnapshot()
        store.write(GLOBAL, null)
        store.write(TRUSTED, null)
        PermissionKind.entries.forEach { store.write(it.name, null) }
    }

    private fun load() = PermissionSnapshot(
        global = choiceOf(store.read(GLOBAL))?.takeIf { it == PermissionChoice.ALWAYS } ?: PermissionChoice.ASK,
        kinds = PermissionKind.entries.mapNotNull { kind -> choiceOf(store.read(kind.name))?.let { kind to it } }.toMap(),
        trusted = decodeTrusted(store.read(TRUSTED)),
    )

    private fun saveTrusted() = store.write(TRUSTED, encodeTrusted(_state.value.trusted).takeIf { it.isNotEmpty() })

    companion object {
        private const val GLOBAL = "GLOBAL"
        private const val TRUSTED = "TRUSTED"

        private fun choiceOf(value: String?) = PermissionChoice.entries.find { it.name == value }

        private fun clean(value: String) = value.replace('\t', ' ').replace('\n', ' ')

        internal fun encodeTrusted(trusted: Map<TrustedDevice, String>): String =
            trusted.entries.joinToString("\n") { (device, label) ->
                listOf(device.kind.name, clean(device.identity), clean(label)).joinToString("\t")
            }

        internal fun decodeTrusted(value: String?): Map<TrustedDevice, String> =
            value.orEmpty().lineSequence().mapNotNull { line ->
                val parts = line.split('\t')
                val kind = PermissionKind.entries.find { it.name == parts[0] && it.device }
                if (parts.size != 3 || kind == null || parts[1].isEmpty()) null
                else TrustedDevice(kind, parts[1]) to parts[2]
            }.toMap()

        fun of(prefs: SharedPreferences) = PermissionCenter(object : Store {
            override fun read(key: String): String? = prefs.getString(key, null)
            override fun write(key: String, value: String?) = prefs.edit().putString(key, value).apply()
        })
    }
}
