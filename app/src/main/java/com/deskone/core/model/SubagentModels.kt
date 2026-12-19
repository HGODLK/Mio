package com.deskone.core.model

import org.json.JSONObject

/**
 * 子代理权限档位。当前只提供“跟随主代理”和“只读限制”：
 * 只读通过 Claude Code 的 PreToolUse 工具钩子拒绝子代理的写操作与命令，不触碰主代理权限。
 * workspace-write / danger-full-access 作为协议字段保留，用于兼容旧数据与将来真实支持的后端，
 * 但不会在界面上提供，也不会为了设置子代理而提高主代理权限。
 */
enum class SubagentPermission(val id: String, val label: String, val detail: String) {
    INHERIT("inherit", "跟随主代理", "子代理沿用主代理的权限模式"),
    READ_ONLY("read-only", "仅只读", "子代理只能读取与搜索；Claude Code 通过工具钩子拒绝写操作与命令，不影响主代理权限"),
    WORKSPACE("workspace-write", "工作区内修改", "当前后端未提供仅限制子代理的接口，不会下发"),
    FULL("danger-full-access", "完全权限", "不会用于提高子代理或主代理权限"),
}

/** 单个后端对子代理配置的真实支持能力，与主机返回的 capabilities 保持一致。 */
data class SubagentFeatureSupport(
    val model: Boolean = false,
    val effort: Boolean = false,
    val maxConcurrent: Boolean = false,
    val permission: Boolean = false,
    val nested: Boolean = false,
    val instructions: Boolean = false,
) {
    val any: Boolean get() = model || effort || maxConcurrent || permission || nested || instructions

    val summary: String
        get() = buildList {
            if (model) add("默认模型")
            if (effort) add("思考强度")
            if (maxConcurrent) add("最大并发")
            if (nested) add("嵌套创建")
            if (instructions) add("追加指令")
            if (permission) add("只读限制")
        }.joinToString("、").ifEmpty { "不支持独立配置" }

    companion object {
        fun fromJson(json: JSONObject?): SubagentFeatureSupport {
            if (json == null) return SubagentFeatureSupport()
            return SubagentFeatureSupport(
                model = json.optBoolean("model", false),
                effort = json.optBoolean("effort", false),
                maxConcurrent = json.optBoolean("maxConcurrent", false),
                permission = json.optBoolean("permission", false),
                nested = json.optBoolean("nested", false),
                instructions = json.optBoolean("instructions", false),
            )
        }
    }
}

/** 设置页展示与无主机时回退用的能力表：只列经过验证已有真实接口的后端。 */
object SubagentSupport {
    val claude = SubagentFeatureSupport(
        model = true,
        effort = true,
        maxConcurrent = true,
        permission = true,
        nested = true,
        instructions = true,
    )
    val codex = SubagentFeatureSupport(maxConcurrent = true, nested = true)
    val known: Map<String, SubagentFeatureSupport> = linkedMapOf("claude" to claude, "codex" to codex)
    val anyPermissionSupported: Boolean = known.values.any { it.permission }

    fun forBackend(backendId: String): SubagentFeatureSupport = known[backendId] ?: SubagentFeatureSupport()

    fun backendLabel(backendId: String): String = when (backendId) {
        "claude" -> "Claude Code"
        "codex" -> "Codex"
        "acp:dsh" -> "DSH"
        "acp:agy" -> "Antigravity"
        "acp:pi" -> "Pi"
        "acp:gemini" -> "Gemini CLI"
        "acp:opencode" -> "OpenCode"
        "acp:qwen" -> "Qwen Code"
        else -> backendId
    }
}

/** 全局子代理配置：空字符串/0 都表示跟随主代理或后端默认值。 */
data class SubagentRuntimeConfig(
    val model: String = "",
    val effort: String = "",
    val maxConcurrent: Int = 0,
    val permission: SubagentPermission = SubagentPermission.INHERIT,
    val allowNested: Boolean = true,
    val instructionsEnabled: Boolean = false,
    val instructions: String = "",
) {
    /** 实际会下发给支持后端的子代理追加指令（关闭或空白时不注入）。 */
    val effectiveInstructions: String get() = if (instructionsEnabled) instructions.trim() else ""

    fun normalized(): SubagentRuntimeConfig = copy(
        model = model.trim().take(MaxModelChars),
        effort = effort.trim().let { if (it in EffortLevels) it else "" },
        maxConcurrent = maxConcurrent.coerceIn(0, MaxConcurrent),
        // 未提供真实接口的档位不保留在本地设置里，避免界面显示一个不会生效的选中项。
        permission = permission.takeIf { it == SubagentPermission.INHERIT || it == SubagentPermission.READ_ONLY }
            ?: SubagentPermission.INHERIT,
        instructions = instructions.replace("\u0000", "").take(MaxInstructionsChars),
    )

    fun toJson(): JSONObject = JSONObject()
        .put("model", model)
        .put("effort", effort)
        .put("maxConcurrent", maxConcurrent)
        .put("permission", permission.id)
        .put("allowNested", allowNested)
        .put("instructionsEnabled", instructionsEnabled)
        .put("instructions", instructions)

    companion object {
        const val MaxModelChars = 256
        const val MaxConcurrent = 8
        const val MaxInstructionsChars = 20_000
        val EffortLevels: List<String> = listOf("low", "medium", "high", "xhigh", "max")

        fun fromJson(json: JSONObject?): SubagentRuntimeConfig {
            if (json == null) return SubagentRuntimeConfig()
            val permission = SubagentPermission.entries
                .firstOrNull { it.id == json.optString("permission", SubagentPermission.INHERIT.id) }
                ?: SubagentPermission.INHERIT
            return SubagentRuntimeConfig(
                model = json.optString("model", ""),
                effort = json.optString("effort", ""),
                maxConcurrent = json.optInt("maxConcurrent", 0),
                permission = permission,
                allowNested = if (json.has("allowNested")) json.optBoolean("allowNested", true) else true,
                instructionsEnabled = json.optBoolean("instructionsEnabled", false),
                instructions = json.optString("instructions", ""),
            ).normalized()
        }
    }
}

/** 本地 SharedPreferences 与主机协议共用的 JSON 编解码；坏数据回退默认值。 */
object SubagentRuntimeConfigCodec {
    fun encode(value: SubagentRuntimeConfig): String = value.normalized().toJson().toString()

    fun decode(raw: String?): SubagentRuntimeConfig {
        if (raw.isNullOrBlank()) return SubagentRuntimeConfig()
        return runCatching { SubagentRuntimeConfig.fromJson(JSONObject(raw)) }.getOrDefault(SubagentRuntimeConfig())
    }
}