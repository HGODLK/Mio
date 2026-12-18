package com.deskone.core.model

/** DSH 模型目录里的一个选择项；API Key 始终只保存在 DSH 自己的凭据库里。 */
data class EngineModelOption(
    val provider: String,
    val providerName: String,
    val modelId: String,
    val name: String,
    val reasoningLevels: List<String> = emptyList(),
    val defaultEffort: String? = null,
    val contextWindow: Int = 128_000,
) {
    val key: String get() = "$provider/$modelId"
    val displayName: String get() = name.ifBlank { modelId }
    val reasoningSupported: Boolean get() = reasoningLevels.isNotEmpty()
}

fun defaultEffortFor(model: EngineModelOption, saved: String?): String {
    if (model.reasoningLevels.isEmpty()) return ""
    if (saved != null && saved in model.reasoningLevels) return saved
    if (model.defaultEffort != null && model.defaultEffort in model.reasoningLevels) return model.defaultEffort
    return model.reasoningLevels.firstOrNull { it == "high" } ?: model.reasoningLevels.first()
}

/** 思考强度在界面上的中文名字。 */
fun effortTitle(level: String): String = when (level.lowercase()) {
    "off" -> "关闭"
    "minimal" -> "最小"
    "low" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "xhigh" -> "超高"
    "max" -> "最大"
    else -> level
}
