package com.mio.core.model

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
    /** 输出超过客户端缓冲上限时保留末尾并明确标记，避免静默丢内容或无限占内存。 */
    val resultTruncated: Boolean = false,
    val diff: FileDiff? = null,
    val targetPath: String? = null,
    /** 工具实际执行耗时；0 表示未执行或旧记录。 */
    val durationMs: Long = 0L,
    /** 真实事件时间，用于运行中计时；旧记录为 0。 */
    val startedAtMs: Long = 0L,
    val endedAtMs: Long = 0L,
    val generating: Boolean = false,
    val generationMs: Long = 0L,
    val imageIds: List<String> = emptyList(),
)

enum class ToolCallStatus { RUNNING, WAITING_APPROVAL, SUCCESS, DENIED, FAILED, INTERRUPTED }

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
    /** 真实事件顺序；旧数据由 [legacyMessageBlocks] 兼容。 */
    val blocks: List<MessageContentBlock> = emptyList(),
    val safetyGate: SafetyGateState? = null,
    val questionGate: QuestionGateState? = null,
    val streaming: Boolean = false,
    val error: String? = null,
    val modelId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /** 整轮回复从发出到结束的耗时；0 表示仍在生成或旧记录。 */
    val durationMs: Long = 0L,
    /** 仅用户消息：本地提交与主机回传的合并标识。 */
    val clientMessageId: String? = null,
    /** 后端原生消息/轮次锚点，用于原生分叉与回退；旧记录为 null。 */
    val nativeAnchor: String? = null,
    val imageIds: List<String> = emptyList(),
    val sendState: SendState = SendState.SENT,
    /** 只有主机明确上报 Token 时才记录，否则保持 null。 */
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val interrupted: Boolean = false,
)

enum class TitleKind { PLACEHOLDER, PREVIEW, MODEL, MANUAL, BRANCH }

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
    /** 客户端已建立但尚未发送首条消息的预备会话；发送后清除，不写入正式历史。 */
    val prepared: Boolean = false,
    /** 该会话固定的模型来源；旧会话为 null，表示沿用平台默认，不被新对话设置覆盖。 */
    val modelSource: ModelSource? = null,
    val modelChannelId: String? = null,
    val modelChannelName: String? = null,
    val editContext: String? = null,
    val archived: Boolean = false,
    /** 标题来源；旧记录为 null，读取时按内容推断。 */
    val titleKind: TitleKind? = null,
) {
    val isDraft: Boolean get() = !archived && messages.isEmpty() && (prepared || (remoteSessionId.isNullOrBlank() && id.startsWith("draft-")))
}

data class Project(
    val id: String,
    val name: String,
    val relativePath: String,
    val workspaceId: String? = null,
    val guestPath: String? = null,
    val storageKind: WorkspaceStorageKind = WorkspaceStorageKind.DEFAULT,
    /** SAF 源目录授权 URI；运行时操作的是 rootfs 内真实工作副本。 */
    val sourceTreeUri: String? = null,
    val locationLabel: String = "/root/workspace",
    /** 仅供本地文件窗口使用，不进入工作区列表、会话或运行时。 */
    val browserOnly: Boolean = false,
)

enum class WorkspaceStorageKind(val label: String) {
    DEFAULT("Mio 工作区"),
    LOCAL("本地工作区"),
    DEVICE_DIRECT("设备目录 · 直连"),
    SAF_WORKING_COPY("外部目录 · 工作副本"),
}
