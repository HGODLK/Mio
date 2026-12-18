package com.deskone.data.network

import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.ModelProfile
import org.json.JSONObject

sealed interface ConversationItem {
    data class User(val text: String) : ConversationItem
    data class Assistant(
        val text: String,
        val toolCalls: List<LlmToolCall> = emptyList(),
    ) : ConversationItem
    data class ToolResult(
        val callId: String,
        val name: String,
        val content: String,
        val isError: Boolean = false,
    ) : ConversationItem
}

data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

data class LlmToolDefinition(
    val name: String,
    val description: String,
    val parameters: JSONObject,
)

data class LlmStreamResult(
    val text: String,
    val thinking: String,
    val toolCalls: List<LlmToolCall>,
    val finishReason: String? = null,
)

class ModelRequestException(message: String, val statusCode: Int? = null) : Exception(message)

class StreamSink(
    val onThinking: suspend (String) -> Unit,
    val onText: suspend (String) -> Unit,
)

interface ModelGateway {
    suspend fun stream(
        profile: ModelProfile,
        apiKey: String?,
        systemPrompt: String,
        items: List<ConversationItem>,
        effort: String?,
        tools: List<LlmToolDefinition>,
        sink: StreamSink,
    ): LlmStreamResult

    suspend fun testConnection(profile: ModelProfile, apiKey: String?): ConnectionTestResult
}

object Redactor {
    fun message(raw: String?, secret: String? = null): String {
        var text = raw.orEmpty()
        if (!secret.isNullOrBlank()) text = text.replace(secret, "[已隐藏凭据]")
        text = text.replace(Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+"), "Bearer [已隐藏]")
        text = text.replace(Regex("sk-[A-Za-z0-9._~+/=-]{6,}"), "[已隐藏凭据]")
        return text.replace(Regex("\\s+"), " ").trim().take(800)
    }
}

/**
 * org.json 的 optString 在字段为 JSON null 时会返回字符串 "null"，
 * 这里统一把 JSON null 当作空串，避免流式增量把 "null" 拼进思考链或正文。
 */
internal fun JSONObject.optText(name: String): String {
    if (!has(name) || isNull(name)) return ""
    val raw = opt(name) ?: return ""
    if (raw === JSONObject.NULL) return ""
    val textValue = raw as? String ?: raw.toString()
    return if (textValue == "null") "" else textValue
}