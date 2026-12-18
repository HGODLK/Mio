package com.deskone.dsh

import org.json.JSONObject

/** AgentTranscript 折叠 ACP 事件需要的审批与提问描述；不再包含旧 DSH 引擎会话模型。 */
data class ApprovalRequest(
    val eventId: String,
    val sessionId: String,
    val toolName: String,
    val callId: String?,
    val reason: String?,
    val displayReason: Map<String, String> = emptyMap(),
    val raw: JSONObject = JSONObject(),
) {
    fun describe(language: String): String = reason ?: displayReason[language] ?: displayReason["en"] ?: ""
}

data class QuestionOption(val label: String, val description: String? = null)

data class UserQuestion(
    val id: String,
    val question: String,
    val detail: String? = null,
    val header: String? = null,
    val options: List<QuestionOption> = emptyList(),
    val multiSelect: Boolean = false,
    val intent: JSONObject? = null,
)

data class UserQuestionRequest(
    val eventId: String,
    val sessionId: String,
    val questions: List<UserQuestion>,
    val waitCallId: String? = null,
    val timed: Boolean = false,
    val raw: JSONObject = JSONObject(),
)