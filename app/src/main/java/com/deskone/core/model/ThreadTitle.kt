package com.deskone.core.model

/** 首条有效用户消息生成短标题；只用于本地默认标题缺失时，主机正式标题优先。 */
object ThreadTitle {
    private val defaultTitles = setOf("", "新对话", "DSH", "Claude Code", "Codex", "Antigravity")

    fun isDefault(title: String): Boolean = title.trim() in defaultTitles

    fun fromUserMessage(text: String, maxCodePoints: Int = 24): String? {
        if (maxCodePoints <= 0) return null
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() } ?: return null
        val flat = line.replace(Regex("\\s+"), " ").trimStart('#', '>', '-', '*', ' ').trim()
        if (flat.isBlank()) return null
        val count = flat.codePointCount(0, flat.length)
        if (count <= maxCodePoints) return flat
        val end = flat.offsetByCodePoints(0, maxCodePoints)
        return flat.substring(0, end).trimEnd() + "…"
    }
}
