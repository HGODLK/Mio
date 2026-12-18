package com.deskone.core.model

enum class MessageRole { USER, ASSISTANT }

enum class DiffLineType { CONTEXT, ADDED, DELETED }

data class DiffLine(
    val type: DiffLineType,
    val oldLine: Int?,
    val newLine: Int?,
    val text: String,
)

data class FileDiff(
    val path: String,
    val lines: List<DiffLine>,
    val added: Int,
    val deleted: Int,
    val isBinary: Boolean = false,
)

data class ToolCallState(
    val id: String,
    val name: String,
    val argumentsJson: String,
    val status: ToolCallStatus = ToolCallStatus.RUNNING,
    val summary: String = "",
    val result: String = "",
    val diff: FileDiff? = null,
    val targetPath: String? = null,
    /** 工具实际执行耗时；0 表示未执行或旧记录。 */
    val durationMs: Long = 0L,
)

enum class ToolCallStatus { RUNNING, WAITING_APPROVAL, SUCCESS, DENIED, FAILED }

enum class GateStatus { PENDING, APPROVED, DENIED }

data class QuestionOptionState(
    val label: String,
    val description: String? = null,
)

data class QuestionGateState(
    val eventId: String,
    val sessionId: String,
    val question: String,
    val detail: String? = null,
    val options: List<QuestionOptionState> = emptyList(),
    val status: GateStatus = GateStatus.PENDING,
    val selected: List<String> = emptyList(),
)

data class SafetyGateState(
    val id: String,
    val toolCallId: String,
    val toolName: String,
    val targetPath: String,
    val reason: String,
    val diff: FileDiff?,
    val status: GateStatus = GateStatus.PENDING,
)

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val content: String = "",
    val thinking: String = "",
    val thinkingDurationMs: Long = 0L,
    val thinkingRunning: Boolean = false,
    val toolCalls: List<ToolCallState> = emptyList(),
    val safetyGate: SafetyGateState? = null,
    val questionGate: QuestionGateState? = null,
    val streaming: Boolean = false,
    val error: String? = null,
    val modelId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /** 整轮回复从发出到结束的耗时；0 表示仍在生成或旧记录。 */
    val durationMs: Long = 0L,
)

data class ChatThread(
    val id: String,
    val projectId: String,
    val title: String,
    val messages: List<ChatMessage> = emptyList(),
    val contextTrayVisible: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val backend: AgentBackend = AgentBackend.NONE,
    val remoteSessionId: String? = null,
    val archived: Boolean = false,
)

data class Project(
    val id: String,
    val name: String,
    val relativePath: String,
    val workspaceId: String? = null,
    val guestPath: String? = null,
)
