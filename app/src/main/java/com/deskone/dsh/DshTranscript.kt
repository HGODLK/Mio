package com.deskone.dsh

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.FileDiff
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.data.workspace.LineDiff
import org.json.JSONObject
import java.util.TreeMap

data class DshToolPresentation(
    val verb: String,
    val summary: String,
    val targetPath: String?,
    val addedLines: Int?,
    val removedLines: Int?,
    val diff: FileDiff?,
)

/** 上游 tool_view.dart 的工具名与参数映射，供任何会话界面复用。 */
object DshToolPresenter {
    fun describe(name: String, argumentsJson: String): DshToolPresentation {
        val args = runCatching { JSONObject(argumentsJson) }.getOrNull()
        fun arg(key: String): String? = args?.optString(key)?.takeIf { it.isNotEmpty() }
        val path = arg("file_path") ?: arg("path")
        val (verb, summary) = when (name) {
            "bash", "pwsh", "terminal" -> "运行" to oneLine(arg("command") ?: arg("description").orEmpty())
            "str_replace_editor" -> when (arg("command")) {
                "view" -> "读取" to path.orEmpty()
                "create" -> "写入" to path.orEmpty()
                else -> "编辑" to path.orEmpty()
            }
            "read" -> "读取" to path.orEmpty()
            "write" -> "写入" to path.orEmpty()
            "edit" -> "编辑" to path.orEmpty()
            "grep" -> "搜索" to listOfNotNull(arg("pattern"), arg("path")).joinToString(" · ")
            "glob" -> "搜索" to arg("pattern").orEmpty()
            "web_search" -> "搜索网页" to arg("query").orEmpty()
            "web_fetch" -> "打开网页" to arg("url").orEmpty().removePrefix("https://").removePrefix("http://")
            "todo_write" -> "更新计划" to args?.optJSONArray("todos")?.let { "${it.length()} 项" }.orEmpty()
            "read_image" -> "查看图片" to path.orEmpty()
            "present" -> "整理文件" to path.orEmpty()
            "" -> "调用工具" to ""
            else -> name to (arg("command") ?: arg("file_path") ?: arg("path") ?: arg("pattern") ?: arg("query") ?: arg("url") ?: arg("description") ?: arg("prompt") ?: arg("name").orEmpty())
        }
        val diff = diffFor(name, args, path)
        return DshToolPresentation(verb, summary, path, diff?.added, diff?.deleted, diff)
    }

    private fun diffFor(name: String, args: JSONObject?, path: String?): FileDiff? {
        if (args == null) return null
        val old: String?
        val new: String?
        when (name) {
            "edit" -> { old = args.optString("old_string"); new = args.optString("new_string") }
            "write" -> { old = ""; new = args.optString("content") }
            "str_replace_editor" -> when (args.optString("command")) {
                "str_replace" -> { old = args.optString("old_str"); new = args.optString("new_str") }
                "create" -> { old = ""; new = args.optString("file_text") }
                else -> return null
            }
            else -> return null
        }
        if (new == null || (name != "write" && old == null)) return null
        return LineDiff.compute(path ?: "file", old.orEmpty(), new)
    }

    private fun oneLine(text: String): String = text.trim().replace(Regex("""\s+"""), " ").take(160)
}

private class ToolBuilder(
    val callId: String,
    var name: String,
    var argumentsJson: String,
    val callSeq: Int?,
    val startedAt: Long?,
) {
    var resultText: String = ""
    var error: String? = null
    var endedAt: Long? = null
    var approvalAsked: Boolean = false
    var approvalOutcome: String? = null
    var turnEnded: Boolean = false
}

private class TurnBuilder(val turn: Int, val startSeq: Int) {
    var startedAt: Long? = null
    var endedAt: Long? = null
    var endKind: String? = null
    var endError: String? = null
    var interrupted: Boolean = false
    var model: String? = null
    val textParts = ArrayList<String>()
    val reasoningParts = ArrayList<String>()
    val tools = LinkedHashMap<String, ToolBuilder>()
    val stepKeys = LinkedHashSet<String>()
}

private class DraftAttempt(val attemptId: String, val turn: Int, val step: Int, val startedAfterSeq: Int) {
    var streaming: Boolean = true
    var nextIndex: Int = 0
    val blocks = TreeMap<Int, DraftBlock>()
    val text = StringBuilder()
    val reasoning = StringBuilder()
    val tools = LinkedHashMap<String, DraftTool>()
    val rowKey: String get() = "m$turn.$step"

    fun apply(chunk: JSONObject) {
        val index = chunk.optInt("index", 0)
        when (chunk.optString("type")) {
            "block-start" -> blocks[index] = DraftBlock(chunk.optString("blockType"))
            "text-delta" -> {
                blocks.getOrPut(index) { DraftBlock("text") }
                text.append(chunk.optString("text"))
            }
            "reasoning-delta" -> {
                blocks.getOrPut(index) { DraftBlock("reasoning") }
                reasoning.append(chunk.optString("text"))
            }
            "tool-call-delta" -> {
                blocks.getOrPut(index) { DraftBlock("tool-call") }
                val id = chunk.optString("id").ifEmpty { "draft-$attemptId-$index" }
                val existing = tools.getOrPut(id) { DraftTool(id, chunk.optString("name"), index) }
                if (chunk.optString("name").isNotEmpty()) existing.name = chunk.optString("name")
                existing.arguments.append(chunk.optString("argumentsDelta"))
            }
            "block-end" -> {
                val block = chunk.optJSONObject("block") ?: return
                if (block.optString("type") == "tool-call") {
                    val id = block.optString("id").ifEmpty { "draft-$attemptId-$index" }
                    val existing = tools.getOrPut(id) { DraftTool(id, block.optString("name"), index) }
                    if (block.optString("name").isNotEmpty()) existing.name = block.optString("name")
                    if (block.optString("arguments").isNotEmpty()) existing.arguments = StringBuilder(block.optString("arguments"))
                }
            }
            "finish" -> streaming = false
        }
    }
}

private class DraftBlock(val type: String)
private class DraftTool(var id: String, var name: String, val blockIndex: Int) {
    var arguments = StringBuilder()
}


/** 将 session/follow 的持久事件与流式草稿折叠成 DeskOne 对话消息。 */
class DshTranscript {
    private val log = TreeMap<Int, SessionLogEvent>()
    private val drafts = LinkedHashMap<String, DraftAttempt>()
    private val approvals = LinkedHashMap<String, ApprovalRequest>()
    private val durableApprovalOutcome = mutableMapOf<String, String>()
    private val durableApprovalCall = mutableMapOf<String, String?>()

    var cursor: Int = -1
        private set
    var title: String? = null
        private set
    var running: Boolean = false
        private set
    val unknownEventTypes = LinkedHashSet<String>()
    val pendingApprovals: List<ApprovalRequest> get() = approvals.values.toList()
    val events: List<SessionLogEvent> get() = log.values.toList()

    fun clear(resetCursor: Boolean = true) {
        log.clear()
        drafts.clear()
        approvals.clear()
        durableApprovalOutcome.clear()
        durableApprovalCall.clear()
        unknownEventTypes.clear()
        if (resetCursor) cursor = -1
        running = false
    }

    fun applySnapshot(snapshot: SessionSnapshot, resync: Boolean = false) {
        if (!resync) {
            log.clear()
            drafts.clear()
            cursor = snapshot.cursor
        }
        snapshot.events.forEach { log[it.seq] = it }
        cursor = maxOf(cursor, snapshot.cursor)
        snapshot.activeAttempt?.let { attempt ->
            val draft = DraftAttempt(attempt.attemptId, attempt.turn, attempt.step, attempt.startedAfterSeq)
            draft.nextIndex = attempt.nextIndex
            attempt.chunks.forEach(draft::apply)
            drafts[attempt.attemptId] = draft
        }
        rebuildDerived()
    }

    /** 返回 false 表示 seq 已被处理过（或落在当前游标之前）。 */
    fun applyEvent(event: SessionLogEvent): Boolean {
        if (event.seq < 0 || event.seq <= cursor) return false
        log[event.seq] = event
        cursor = event.seq
        if (event.type == "assistant/message" || event.type == "assistant/attempt") {
            val turn = event.data.optInt("turn")
            val step = event.data.optInt("step")
            drafts.values.removeAll { it.turn == turn && it.step == step && it.startedAfterSeq < event.seq }
        }
        rebuildDerived()
        return true
    }

    /** 允许补洞页先把中间 seq 写入；重复 seq 不产生重复。 */
    fun mergeHistory(events: List<SessionLogEvent>) {
        events.forEach { event -> if (event.seq > cursor || !log.containsKey(event.seq)) log[event.seq] = event }
        if (events.isNotEmpty()) cursor = maxOf(cursor, events.maxOf { it.seq })
        rebuildDerived()
    }

    fun applyStreamFrame(frame: AssistantStreamFrame): Boolean {
        when (frame.type) {
            "start" -> {
                val draft = drafts[frame.attemptId] ?: DraftAttempt(
                    attemptId = frame.attemptId,
                    turn = frame.turn ?: currentTurnNumber(),
                    step = frame.step ?: 0,
                    startedAfterSeq = frame.startedAfterSeq ?: cursor,
                )
                drafts[frame.attemptId] = draft
                return true
            }
            "chunk" -> {
                val draft = drafts[frame.attemptId] ?: return false
                val index = frame.index ?: 0
                if (index < draft.nextIndex) return false
                frame.chunk?.let(draft::apply)
                draft.nextIndex = index + 1
                return true
            }
            "end" -> {
                val draft = drafts[frame.attemptId] ?: return false
                draft.streaming = false
                return true
            }
            else -> return false
        }
    }

    fun applyApproval(request: ApprovalRequest) {
        approvals[request.eventId] = request
    }

    fun cancelApproval(eventId: String) {
        approvals.remove(eventId)
    }

    fun messages(): List<ChatMessage> {
        val userMessages = ArrayList<Pair<Int, ChatMessage>>()
        val turns = LinkedHashMap<Int, TurnBuilder>()
        for (event in log.values) {
            when (event.type) {
                "user/message" -> {
                    val source = event.data.optJSONObject("source")
                    val kind = source?.optString("kind").orEmpty()
                    if (kind.isEmpty() || kind == "user") {
                        val text = messageText(event.data)
                        if (text.isNotBlank()) userMessages += event.seq to ChatMessage(
                            id = "u${event.seq}",
                            role = MessageRole.USER,
                            content = text,
                            createdAt = event.time,
                        )
                    }
                }
                "turn/start" -> {
                    val turn = event.data.optInt("turn", turns.size)
                    turns.getOrPut(turn) { TurnBuilder(turn, event.seq) }.startedAt = event.time
                }
                "assistant/message" -> {
                    val turn = event.data.optInt("turn", turns.size)
                    val builder = turns.getOrPut(turn) { TurnBuilder(turn, event.seq) }
                    val step = event.data.optInt("step")
                    builder.stepKeys += "m$turn.$step"
                    val message = event.data.optJSONObject("message") ?: JSONObject()
                    appendMessage(builder, message, event.seq, event.time)
                    message.optJSONObject("source")?.optString("model")?.takeIf { it.isNotEmpty() }?.let { builder.model = it }
                    if (event.data.optBoolean("interrupted", false)) builder.interrupted = true
                    if (builder.startedAt == null) builder.startedAt = event.time
                }
                "assistant/attempt" -> {
                    val turn = event.data.optInt("turn", turns.size)
                    val builder = turns.getOrPut(turn) { TurnBuilder(turn, event.seq) }
                    builder.stepKeys += "m$turn.${event.data.optInt("step")}"
                }
                "tool/call" -> {
                    val turn = event.data.optInt("turn", turns.size)
                    val builder = turns.getOrPut(turn) { TurnBuilder(turn, event.seq) }
                    val callId = event.data.optString("callId").ifEmpty { "call-${event.seq}" }
                    val existing = builder.tools[callId]
                    if (existing == null) {
                        builder.tools[callId] = ToolBuilder(
                            callId, event.data.optString("name"), event.data.optString("arguments"), event.seq, event.time,
                        )
                    } else {
                        existing.name = event.data.optString("name").ifEmpty { existing.name }
                        existing.argumentsJson = event.data.optString("arguments").ifEmpty { existing.argumentsJson }
                    }
                    if (builder.startedAt == null) builder.startedAt = event.time
                }
                "tool/result" -> {
                    val turn = event.data.optInt("turn", turns.size)
                    val builder = turns.getOrPut(turn) { TurnBuilder(turn, event.seq) }
                    val message = event.data.optJSONObject("message") ?: JSONObject()
                    val callId = message.optString("toolCallId").ifEmpty { event.data.optString("callId") }
                    val tool = builder.tools.getOrPut(callId.ifEmpty { "call-${event.seq}" }) {
                        ToolBuilder(callId.ifEmpty { "call-${event.seq}" }, "tool", "", null, null)
                    }
                    tool.resultText = messageText(message)
                    val error = event.data.optJSONObject("error")
                    tool.error = when {
                        error != null -> error.optString("reason").ifEmpty { error.optString("code").ifEmpty { error.optString("name").ifEmpty { "工具调用失败" } } }
                        message.optBoolean("isError", false) -> tool.resultText.ifEmpty { "工具调用失败" }
                        else -> null
                    }
                    tool.endedAt = event.time
                }
                "turn/end" -> {
                    val turn = event.data.optInt("turn", turns.size)
                    val builder = turns.getOrPut(turn) { TurnBuilder(turn, event.seq) }
                    builder.endedAt = event.time
                    val reason = event.data.optJSONObject("reason")
                    builder.endKind = reason?.optString("kind") ?: "unknown"
                    builder.endError = reason?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() }
                    if (builder.endKind == "aborted" || builder.endKind == "interrupted") builder.interrupted = true
                    builder.tools.values.forEach { it.turnEnded = true }
                }
                "session/title" -> title = event.data.optString("title").takeIf { it.isNotEmpty() } ?: title
                "model/selection" -> {
                    val selection = event.data.optString("model").takeIf { it.isNotEmpty() }
                    if (selection != null) turns.values.lastOrNull()?.model = selection
                }
                "approval/asked" -> {
                    val approvalId = event.data.optString("id")
                    val callId = event.data.optString("callId").takeIf { it.isNotEmpty() }
                    durableApprovalCall[approvalId] = callId
                    callId?.let { turns.values.lastOrNull()?.tools?.get(it)?.approvalAsked = true }
                }
                "approval/decided" -> {
                    val approvalId = event.data.optString("id")
                    durableApprovalOutcome[approvalId] = event.data.optString("outcome")
                    durableApprovalCall[approvalId]?.let { callId ->
                        turns.values.lastOrNull()?.tools?.get(callId)?.approvalOutcome = event.data.optString("outcome")
                    }
                }
                else -> if (event.type.isNotBlank()) unknownEventTypes += event.type
            }
        }

        val rows = ArrayList<Pair<Int, ChatMessage>>()
        rows += userMessages
        for (builder in turns.values) rows += builder.startSeq to buildTurnMessage(builder)
        val durableRowKeys = turns.values.flatMap { it.stepKeys }.toSet()
        for (draft in drafts.values) {
            if (draft.rowKey !in durableRowKeys) rows += cursor + 1 to buildDraftMessage(draft)
        }
        val ordered = rows.sortedBy { it.first }.map { it.second }.toMutableList()
        attachPendingApprovals(ordered)
        return ordered
    }

    private fun buildTurnMessage(builder: TurnBuilder): ChatMessage {
        val streaming = builder.endedAt == null && (running || builder.turn == currentTurnNumber())
        val tools = builder.tools.values.map { tool ->
            val presentation = DshToolPresenter.describe(tool.name, tool.argumentsJson)
            val status = when {
                tool.approvalOutcome == "rejected" || tool.approvalOutcome == "cancelled" -> ToolCallStatus.DENIED
                tool.error != null -> ToolCallStatus.FAILED
                tool.endedAt != null -> ToolCallStatus.SUCCESS
                tool.approvalAsked || approvals.values.any { it.callId == tool.callId } -> ToolCallStatus.WAITING_APPROVAL
                tool.turnEnded -> ToolCallStatus.DENIED
                else -> ToolCallStatus.RUNNING
            }
            ToolCallState(
                id = tool.callId,
                name = tool.name,
                argumentsJson = tool.argumentsJson,
                status = status,
                summary = presentation.summary,
                result = tool.resultText,
                diff = presentation.diff,
                targetPath = presentation.targetPath,
                durationMs = if (tool.endedAt != null && tool.startedAt != null) (tool.endedAt!! - tool.startedAt!!).coerceAtLeast(0) else 0L,
            )
        }
        val content = builder.textParts.joinToString("\n\n")
        val thinking = builder.reasoningParts.joinToString("\n\n")
        val duration = if (builder.endedAt != null && builder.startedAt != null) (builder.endedAt!! - builder.startedAt!!).coerceAtLeast(0) else 0L
        val error = if (builder.endKind == "error" || builder.endKind == "blocked" || builder.endKind == "max-tokens") {
            builder.endError ?: if (builder.endKind == "max-tokens") "回复达到长度上限" else "本轮执行失败"
        } else null
        return ChatMessage(
            id = "turn-${builder.turn}",
            role = MessageRole.ASSISTANT,
            content = content,
            thinking = thinking,
            thinkingDurationMs = if (thinking.isNotEmpty()) duration else 0L,
            thinkingRunning = streaming && thinking.isNotEmpty(),
            toolCalls = tools,
            streaming = streaming,
            error = error,
            modelId = builder.model.orEmpty(),
            createdAt = builder.startedAt ?: 0L,
            durationMs = duration,
        )
    }

    private fun buildDraftMessage(draft: DraftAttempt): ChatMessage {
        val tools = draft.tools.values.map { tool ->
            val presentation = DshToolPresenter.describe(tool.name, tool.arguments.toString())
            ToolCallState(
                id = tool.id,
                name = tool.name,
                argumentsJson = tool.arguments.toString(),
                status = ToolCallStatus.RUNNING,
                summary = presentation.summary,
                diff = presentation.diff,
                targetPath = presentation.targetPath,
            )
        }
        return ChatMessage(
            id = "draft-${draft.attemptId}",
            role = MessageRole.ASSISTANT,
            content = draft.text.toString(),
            thinking = draft.reasoning.toString(),
            thinkingRunning = draft.streaming && draft.reasoning.isNotEmpty(),
            toolCalls = tools,
            streaming = draft.streaming,
            createdAt = log.values.lastOrNull()?.time ?: 0L,
        )
    }

    private fun attachPendingApprovals(messages: MutableList<ChatMessage>) {
        for (request in approvals.values) {
            val index = messages.indexOfLast { message ->
                message.role == MessageRole.ASSISTANT && (request.callId == null || message.toolCalls.any { it.id == request.callId })
            }
            if (index < 0) continue
            val message = messages[index]
            val tool = request.callId?.let { id -> message.toolCalls.firstOrNull { it.id == id } }
            messages[index] = message.copy(
                safetyGate = SafetyGateState(
                    id = request.eventId,
                    toolCallId = request.callId.orEmpty(),
                    toolName = request.toolName,
                    targetPath = tool?.targetPath.orEmpty(),
                    reason = request.describe("zh"),
                    diff = tool?.diff,
                    status = GateStatus.PENDING,
                ),
                toolCalls = if (request.callId == null) message.toolCalls else message.toolCalls.map {
                    if (it.id == request.callId) it.copy(status = ToolCallStatus.WAITING_APPROVAL) else it
                },
            )
        }
    }

    private fun appendMessage(builder: TurnBuilder, message: JSONObject, seq: Int, time: Long) {
        val text = messageText(message)
        if (text.isNotEmpty()) builder.textParts += text
        val reasoning = messageReasoning(message)
        if (reasoning.isNotEmpty()) builder.reasoningParts += reasoning
        val content = message.optJSONArray("content")
        if (content != null) {
            for (index in 0 until content.length()) {
                val part = content.optJSONObject(index) ?: continue
                if (part.optString("type") != "tool-call") continue
                val callId = part.optString("id")
                if (callId.isEmpty()) continue
                val existing = builder.tools[callId]
                if (existing == null) {
                    builder.tools[callId] = ToolBuilder(callId, part.optString("name"), part.optString("arguments"), seq, time)
                } else {
                    existing.name = part.optString("name").ifEmpty { existing.name }
                    existing.argumentsJson = part.optString("arguments").ifEmpty { existing.argumentsJson }
                }
            }
        }
    }

    private fun messageText(message: JSONObject): String = message.optJSONArray("content")?.let { array ->
        (0 until array.length()).mapNotNull { index ->
            val part = array.optJSONObject(index) ?: return@mapNotNull null
            if (part.optString("type") == "text") part.optString("text") else null
        }.joinToString("")
    }.orEmpty()

    private fun messageReasoning(message: JSONObject): String = message.optJSONArray("content")?.let { array ->
        (0 until array.length()).mapNotNull { index ->
            val part = array.optJSONObject(index) ?: return@mapNotNull null
            if (part.optString("type") == "reasoning") part.optString("text") else null
        }.joinToString("")
    }.orEmpty()

    private fun currentTurnNumber(): Int = log.values.lastOrNull()?.data?.optInt("turn", 0) ?: 0

    private fun rebuildDerived() {
        val lastStart = log.values.lastOrNull { it.type == "turn/start" || it.type == "step/start" }
        val lastEnd = log.values.lastOrNull { it.type == "turn/end" }
        running = lastStart != null && (lastEnd == null || lastEnd.seq < lastStart.seq)
        title = log.values.lastOrNull { it.type == "session/title" }?.data?.optString("title")?.takeIf { it.isNotEmpty() } ?: title
    }
}
