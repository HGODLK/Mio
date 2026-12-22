package com.mio.ui.settings

import com.mio.core.model.AgentBackend
import com.mio.state.ModelSourceCatalog
import com.mio.state.ToolchainPhase
import java.util.Locale

/*
 * 设置页“模型与 Agent”卡片化的纯逻辑：
 * 选中态合并、模型来源子区形态、登录文案与工具链按钮都从这里推导，
 * Compose 只负责渲染，方便 JVM 单测直接覆盖入口唯一性与状态文案。
 */

internal enum class AgentSourceKind { DSH_PROVIDER, SWITCHABLE, OFFICIAL_ONLY }

internal fun agentSourceKind(backend: AgentBackend): AgentSourceKind? = when {
    backend == AgentBackend.NONE -> null
    ModelSourceCatalog.supportsSource(backend) -> AgentSourceKind.SWITCHABLE
    else -> AgentSourceKind.OFFICIAL_ONLY
}

/**
 * 单张 Agent 卡的操作状态：
 * 当前默认后端只显示静态“使用中”，其余后端显示可点的“使用”；
 * 安装维护降为次级按钮，已安装为“重装”，否则为“下载”。
 */
internal data class AgentCardActionState(
    val inUse: Boolean,
    val primaryLabel: String,
    val primaryStatic: Boolean,
    val primaryEnabled: Boolean,
    val maintenanceLabel: String,
    val maintenanceEnabled: Boolean,
)

internal fun agentCardActionState(
    backend: AgentBackend,
    current: AgentBackend,
    installed: Boolean,
    engineReady: Boolean,
    working: Boolean,
): AgentCardActionState {
    val inUse = backend != AgentBackend.NONE && backend == current
    return AgentCardActionState(
        inUse = inUse,
        primaryLabel = if (inUse) "使用中" else "使用",
        primaryStatic = inUse,
        primaryEnabled = !inUse,
        maintenanceLabel = if (installed) "更新" else "下载",
        maintenanceEnabled = engineReady && !working,
    )
}

/** 卡头只用的安装信息；登录状态不在这里，统一交给官方登录的模型来源子区。 */
internal data class AgentInstallInfo(
    val reported: Boolean,
    val installed: Boolean,
    val version: String? = null,
    val installVersion: String? = null,
    val installing: Boolean = false,
    val engineReady: Boolean = true,
)

/** 卡头状态文案：已安装 / 未安装 + 版本，不再拼接“已登录 / 未登录”。 */
internal fun agentInstallStatusText(info: AgentInstallInfo): String = when {
    info.installing -> "安装中"
    !info.reported -> if (info.engineReady) "未报告" else "等待运行时"
    !info.installed -> listOfNotNull(
        "未安装",
        info.installVersion?.trim()?.takeIf { it.isNotEmpty() }?.let { "可装 $it" },
    ).joinToString(" · ")
    else -> listOfNotNull(
        "已安装",
        info.version?.trim()?.takeIf { it.isNotEmpty() },
        "可更新".takeIf { agentUpdateAvailable(info.version, info.installVersion) },
    ).joinToString(" · ")
}

/** 已装版本低于推荐版时为真；用户主动装了更新的版本不提示。 */
internal fun agentUpdateAvailable(current: String?, recommended: String?): Boolean {
    val own = cliVersion(current) ?: return false
    val target = cliVersion(recommended) ?: return false
    return compareVersions(own, target) < 0
}

/** 按语义化版本比较；预发布低于同号正式版，数字段按数值比较。 */
internal fun compareVersions(left: String, right: String): Int {
    val (a, b) = listOf(left, right).map { it.substringBefore('-').split('.') to it.substringAfter('-', "") }
    compareParts(a.first, b.first).let { if (it != 0) return it }
    if (a.second.isEmpty() || b.second.isEmpty()) return b.second.length.compareTo(a.second.length)
    return compareParts(a.second.split('.'), b.second.split('.'))
}

private fun compareParts(a: List<String>, b: List<String>): Int {
    for (index in 0 until minOf(a.size, b.size)) {
        val x = a[index].toIntOrNull()
        val y = b[index].toIntOrNull()
        val order = when {
            x != null && y != null -> x.compareTo(y)
            x != null -> -1
            y != null -> 1
            else -> a[index].compareTo(b[index])
        }
        if (order != 0) return order
    }
    return a.size.compareTo(b.size)
}

/** 安装推送没有统一的 0–1 进度，按阶段映射到近似进度条。 */
internal fun agentInstallProgressFraction(stage: String): Float = when (stage) {
    "complete" -> 1f
    "starting" -> 0.12f
    "retrying" -> 0.45f
    "output" -> 0.65f
    else -> 0.25f
}

/** 官方登录状态：用于 Claude Code / Codex 的官方登录模式，以及只有账号登录的 Antigravity。 */
internal enum class OfficialLoginState { LOGGED_IN, LOGGED_OUT, UNKNOWN, LOADING }

internal fun officialLoginState(authFromStatus: String?, infoAuth: String?): OfficialLoginState =
    when ((authFromStatus ?: infoAuth)?.trim()?.lowercase(Locale.ROOT)) {
        "ok" -> OfficialLoginState.LOGGED_IN
        "missing" -> OfficialLoginState.LOGGED_OUT
        "unknown" -> OfficialLoginState.UNKNOWN
        else -> OfficialLoginState.LOADING
    }

/** 面向用户的登录状态文案，绝不把 ok / missing 这类原始字段直接展示出来。 */
internal fun officialLoginLabel(state: OfficialLoginState): String = when (state) {
    OfficialLoginState.LOGGED_IN -> "官方账号 · 已登录"
    OfficialLoginState.LOGGED_OUT -> "官方账号 · 未登录"
    OfficialLoginState.UNKNOWN -> "官方账号 · 登录状态未知"
    OfficialLoginState.LOADING -> "官方账号 · 正在读取登录状态"
}

internal enum class OfficialAuthAction { LOGIN, RELOGIN, LOGOUT }

/**
 * 已登出时只给“登录”；其余状态给“重新登录”，支持退出的后端再带一个“退出登录”
 * （退出仅在确认已登录时可点）。不允许退出的后端不显示这个按钮，避免出现必然失败的操作。
 */
internal fun officialAuthActions(state: OfficialLoginState, allowLogout: Boolean = true): List<OfficialAuthAction> = when (state) {
    OfficialLoginState.LOGGED_OUT -> listOf(OfficialAuthAction.LOGIN)
    else -> if (allowLogout) listOf(OfficialAuthAction.RELOGIN, OfficialAuthAction.LOGOUT) else listOf(OfficialAuthAction.RELOGIN)
}

internal fun officialLogoutSupported(backend: AgentBackend): Boolean = backend != AgentBackend.NONE

internal fun officialAuthActionLabel(action: OfficialAuthAction): String = when (action) {
    OfficialAuthAction.LOGIN -> "登录"
    OfficialAuthAction.RELOGIN -> "重新登录"
    OfficialAuthAction.LOGOUT -> "退出登录"
}

internal fun officialAuthActionEnabled(
    action: OfficialAuthAction,
    state: OfficialLoginState,
    working: Boolean,
): Boolean = !working && (action != OfficialAuthAction.LOGOUT || state == OfficialLoginState.LOGGED_IN)

private val NonAccountTokens = setOf(
    "ok", "missing", "unknown", "ready", "error", "failed", "unauthorized", "forbidden",
    "none", "null", "true", "false", "success", "invalid",
    "logged-in", "logged_in", "loggedin", "logged-out", "logged_out",
    "signed-in", "signed_in", "signed-out", "signed_out",
)

private val AccountPattern = Regex("[A-Za-z0-9][A-Za-z0-9._%+@-]{1,79}")

/**
 * 只接受真正的账号标识（邮箱 / 用户名）。
 * ok、missing、登录成功、提示语、链接等一律视为“没有账号信息”，界面不占一行。
 */
internal fun accountLabel(vararg candidates: String?): String? {
    for (raw in candidates) {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) continue
        if (text.lowercase(Locale.ROOT).trim('.', ':', ';', ',', '!') in NonAccountTokens) continue
        if (AccountPattern.matches(text)) return text
    }
    return null
}

/** 服务商来源统一文案：Claude Code / Codex 与 DSH 都用“服务商：当前 xxx”这一种措辞。 */
internal fun providerSourceLine(currentName: String?, hasCandidates: Boolean, missingLabel: String): String {
    val name = currentName?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        name != null -> "服务商：当前 $name"
        hasCandidates -> "服务商：尚未选择"
        else -> missingLabel
    }
}

/**
 * DSH 当前服务商：主机快照是权威值；本机列表只有一个已绑定且可用的服务商时以它为准，
 * 这样在设置页里刚绑定/解绑服务商后无需等快照刷新就能显示正确的“当前 xxx”。
 */
internal fun dshProviderName(hostActive: String?, boundProviderNames: List<String>): String? {
    val host = hostActive?.trim()?.takeIf { it.isNotEmpty() }
    val names = boundProviderNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    return when {
        names.size == 1 -> names.first()
        host != null -> host
        else -> names.firstOrNull()
    }
}

internal data class ToolchainActionState(val label: String, val enabled: Boolean)

/** 工具链卡片唯一的按钮：已安装为“卸载”，进行中显示不可点的状态文案，其余为“下载”。 */
internal fun toolchainActionState(phase: ToolchainPhase): ToolchainActionState = when (phase) {
    ToolchainPhase.INSTALLED -> ToolchainActionState("卸载", enabled = true)
    ToolchainPhase.INSTALLING -> ToolchainActionState("安装中", enabled = false)
    ToolchainPhase.REMOVING -> ToolchainActionState("卸载中", enabled = false)
    ToolchainPhase.NOT_INSTALLED, ToolchainPhase.UNKNOWN, ToolchainPhase.ERROR -> ToolchainActionState("下载", enabled = true)
}
