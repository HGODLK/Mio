package com.deskone.core.model

enum class RuntimeMode(val label: String, val wire: String) {
    DIRECT_LAUNCH("DirectLaunch", "direct"),
    TAWCROOT("tawcroot", "tawcroot"),
    PROOT("PRoot", "proot"),
}

enum class AgentBackend(val label: String, val wire: String) {
    /** 首次启动还没有“上次用过的 Agent”：输入框显示选择入口，不自动下载任何 Agent。 */
    NONE("选择 Agent", ""),
    DSH("DSH", "acp:dsh"),
    CLAUDE_CODE("Claude Code", "claude"),
    CODEX("Codex", "codex"),
    ANTIGRAVITY("Antigravity", "acp:agy");

    companion object {
        /** 按 Host 的后端 id 找界面上对应的那一项；不认识的 ACP 后端按 ACP 一类显示。 */
        fun fromWire(wire: String): AgentBackend = entries.firstOrNull { it.wire == wire }
            ?: when {
                wire.startsWith("acp:") -> ANTIGRAVITY
                wire.startsWith("claude") -> CLAUDE_CODE
                wire.startsWith("codex") -> CODEX
                else -> NONE
            }
    }
}

data class RuntimeStatus(
    val selectedMode: RuntimeMode = RuntimeMode.DIRECT_LAUNCH,
    val importedArchive: String? = null,
    val importedArchiveBytes: Long = 0L,
    val importedSha256: String? = null,
    val rootfsDirectory: String? = null,
    val manifestPresent: Boolean = false,
    val lastStartMessage: String = "尚未导入 rootfs",
)

data class MemoryStatus(
    val usedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val appPidBytes: Long = 0L,
) {
    val usedFraction: Float get() = if (totalBytes > 0) (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

data class ConnectionTestResult(
    val running: Boolean = false,
    val success: Boolean? = null,
    val message: String = "",
    val latencyMs: Long? = null,
)
