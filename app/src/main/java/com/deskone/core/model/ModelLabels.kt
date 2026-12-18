package com.deskone.core.model

import org.json.JSONArray

/** 模型选择与展示用的纯逻辑：只转换界面文字，绝不改变发送给 Agent 的模型 ID。 */
object ModelLabels {
    /** 从网关组合标记（如 ["deskone-gateway","deepseek-v4.1-flash-1214"]）取出真实模型 ID。 */
    fun extractModelId(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        if (value.startsWith("[")) {
            val array = runCatching { JSONArray(value) }.getOrNull()
            if (array != null) {
                val values = (array.length() - 1 downTo 0).mapNotNull { index ->
                    array.optString(index).trim().takeIf { it.isNotEmpty() }
                }
                values.firstOrNull()?.let { return it }
            }
        }
        if (value.startsWith("\"") && value.endsWith("\"") && value.length > 2) return value.substring(1, value.length - 1)
        return value
    }

    /** 已知服务商显示名优先；否则把模型 ID 转为用户能读的名称，不暴露 gateway 内部组合。 */
    fun display(raw: String, names: Map<String, String> = emptyMap()): String {
        val id = extractModelId(raw)
        if (id.isEmpty()) return ""
        names[id]?.trim()?.takeIf { it.isNotEmpty() && it != id }?.let { return it }
        return pretty(id)
    }

    fun pretty(modelId: String): String {
        val value = extractModelId(modelId)
        if (value.isEmpty()) return ""
        val parts = value.split('-', '_', '/').filter { it.isNotEmpty() }
        if (parts.size <= 1) return value
        val brand = when (parts.first().lowercase()) {
            "deepseek" -> "DeepSeek"
            "openai" -> "OpenAI"
            "anthropic" -> "Anthropic"
            "claude" -> "Claude"
            "gemini" -> "Gemini"
            "qwen" -> "Qwen"
            "glm" -> "GLM"
            "kimi" -> "Kimi"
            "gpt" -> "GPT"
            else -> parts.first().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        val rest = parts.drop(1).map { part ->
            when {
                part.length <= 3 && part.all { it.isDigit() } -> part
                Regex("^v?\\d+(?:\\.\\d+)*$").matches(part) -> part.replaceFirstChar { it.uppercase() }
                else -> part.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
        }
        return (listOf(brand) + rest).joinToString(" ")
    }

    /** 权限模式有时由后端直接给出英文名称，界面统一显示中文。 */
    fun modeTitle(id: String?, label: String?): String {
        val key = (id ?: label ?: "").trim()
        val known = when (key.lowercase().replace("_", "-")) {
            "default", "ask", "ask-before-edit", "ask-before-changes" -> "每次询问"
            "accept-edits", "accept-edits-automatically", "auto-edit" -> "自动接受编辑"
            "plan", "read-only", "readonly" -> "只读计划"
            "full-access", "full-auto", "unrestricted" -> "完全访问"
            "bypass-permissions", "bypasspermissions", "yolo" -> "跳过权限确认"
            "danger-full-access" -> "完全访问（谨慎）"
            "workspace-write" -> "仅工作区写入"
            "never-ask" -> "不再询问"
            else -> null
        }
        if (known != null) return known
        val raw = label?.trim().orEmpty()
        return when {
            raw.isEmpty() -> key
            raw.equals(key, true) && key.any { it.isLetter() && it.code < 128 } -> pretty(key)
            else -> raw
        }
    }
}
