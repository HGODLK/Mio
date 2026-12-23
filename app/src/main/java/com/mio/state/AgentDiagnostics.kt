package com.mio.state

import com.mio.core.model.ChatMessage
import com.mio.core.model.MessageRole
import com.mio.core.model.TextBlock
import org.json.JSONObject

// 仅排除主机生成的兼容性提示，保留用户引用、正常回答和实际错误。
private val noticeId = Regex("""n\d+""")
private val diagnostic = Regex(
    """Claude Agent SDK \S+ (?:与验证版本 \S+ 不一致，继续运行|differs from the validated \S+; continuing)""" +
        """|(?:Claude CLI|codex) \S+ (?:未经本版 dsh-tui 验证（已验证：[^）]+），继续运行|is not validated with this dsh-tui \(validated: [^)]+\); continuing)""" +
        """|Model metadata for \S+ not found\. Defaulting to fallback metadata; this can degrade performance and cause issues\.""",
)

private fun isDiagnosticText(text: String) = diagnostic.matches(text) ||
    (text.startsWith("We're changing auto mode to no longer charge for classifier requests in Claude Code.") &&
        text.contains("https://code.claude.com/docs/en/auto-mode-classifier-billing"))

internal fun isAgentDiagnostic(event: JSONObject) =
    event.optString("type") == "notice" && event.optString("level") != "error" &&
        isDiagnosticText(event.optString("text").trim())

private val authNotices = setOf("Codex 需要凭据：用 /login 登录", "Codex needs credentials: sign in with /login")

/** 本地留存的缺少凭据提示；主机仍确认缺失时会重新下发。 */
internal fun isAuthNotice(message: ChatMessage) =
    message.role == MessageRole.ASSISTANT && noticeId.matches(message.id) && message.content.trim() in authNotices

internal fun isAgentDiagnostic(message: ChatMessage): Boolean {
    if (message.role != MessageRole.ASSISTANT || !noticeId.matches(message.id) || message.error != null ||
        message.thinking.isNotEmpty() || message.toolCalls.isNotEmpty() || message.imageIds.isNotEmpty()) return false
    val text = message.content.trim()
    return isDiagnosticText(text) && (message.blocks.isEmpty() || (message.blocks.singleOrNull() as? TextBlock)?.text?.trim() == text)
}
