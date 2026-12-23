package com.mio.dsh

import com.mio.core.model.ApprovalBlock
import com.mio.core.model.ChatMessage
import com.mio.core.model.ErrorBlock
import com.mio.core.model.FileDiff
import com.mio.core.model.GateStatus
import com.mio.core.model.MessageContentBlock
import com.mio.core.model.MessageRole
import com.mio.core.model.QuestionBlock
import com.mio.core.model.QuestionGateState
import com.mio.core.model.QuestionOptionState
import com.mio.core.model.ReasoningBlock
import com.mio.core.model.SafetyGateState
import com.mio.core.model.TextBlock
import com.mio.core.model.ToolCallBlock
import com.mio.core.model.ToolCallState
import com.mio.core.model.ToolCallStatus
import com.mio.data.workspace.LineDiff
import org.json.JSONArray
import org.json.JSONObject

/*
 * 外部 Agent 会话的事件折叠：上游 packages/dsh_client/lib/src/agent_transcript.dart 的 Kotlin 版。
 * 事件类型：session.ready / session.title / turn.start / turn.end / user.message / assistant.delta /
 * assistant.message / tool.call / tool.output / tool.result / permission.request / permission.settled /
 * question.request / question.settled / todo.write / context.* / compaction.* / notice 等。
 * 工具名统一成 DSH 的工具名与参数，界面复用 4.7 的同一套行样式。
 */

data class AgentTodoItem(val content: String, val status: String)

/** 一个外部 Agent 后端工具在 DSH 词汇里的名字与参数。 */
data class AgentToolNormalized(
    val name: String,
    val argumentsJson: String,
    val hidden: Boolean = false,
)

internal object AgentToolNormalizer {
    fun normalize(name: String, argsJson: String, view: JSONObject? = null): AgentToolNormalized {
        val args = runCatching { JSONObject(argsJson) }.getOrNull() ?: JSONObject()
        val title = view?.str("title")
        val display = view?.str("displayKey").orEmpty()

        fun first(vararg keys: String): String? {
            for (key in keys) args.str(key)?.let { return it }
            return null
        }

        fun to(target: String, values: JSONObject): AgentToolNormalized {
            val clean = JSONObject()
            values.keys().forEach { key -> if (!values.isNull(key)) clean.put(key, values.get(key)) }
            return AgentToolNormalized(target, clean.toString())
        }

        fun editTarget(path: String?, oldText: String? = null, newText: String? = null): JSONObject =
            JSONObject().apply {
                if (path != null) put("file_path", path)
                if (oldText != null) put("old_string", oldText)
                if (newText != null) put("new_string", newText)
            }

        if (view?.str("card") == "subagent" && name !in setOf("Agent", "Task", "collab_agent", "spawn_agent", "subagent")) {
            return normalize("subagent", argsJson, view)
        }
        val own = listOf(name, title.orEmpty()).firstOrNull { it.startsWith("mcp__peers__") }
        if (own != null) {
            val tool = own.removePrefix("mcp__peers__")
            return AgentToolNormalized(if (tool == "peers") tool else "peers_$tool", args.toString())
        }
        return when (name) {
            "Bash", "PowerShell", "execute", "exec", "exec_command", "terminal", "run_command",
            "command", "bash_command" -> to("bash", JSONObject().apply {
                put("command", first("command", "cmd", "script", "code", "command_line", "CommandLine") ?: title ?: "")
                args.str("description")?.let { put("description", it) }
            })
            "python", "python3", "Python", "python_exec", "code_interpreter" -> to("bash", JSONObject().apply {
                put("command", first("command", "cmd") ?: "python3 -c " + JSONObject.quote(first("code", "script") ?: title ?: ""))
                args.str("description")?.let { put("description", it) }
            })
            "Read", "read", "read_file", "view_file" -> to("read", JSONObject().apply {
                put("file_path", first("file_path", "path") ?: title ?: "")
                args.opt("offset")?.let { if (it != JSONObject.NULL) put("offset", it) }
                args.opt("limit")?.let { if (it != JSONObject.NULL) put("limit", it) }
            })
            "Write", "write_file", "create_file", "file_write" -> to("write", JSONObject().apply {
                put("file_path", first("file_path", "path") ?: "")
                args.opt("content")?.let { if (it != JSONObject.NULL) put("content", it) }
            })
            "Edit", "edit", "edit_file", "replace_in_file", "replace_file_content" -> to("edit", editTarget(first("file_path", "path") ?: title, first("old_string", "old_text", "old_str"), first("new_string", "new_text", "new_str")))
            "delete_file", "remove_file", "Delete" -> to("delete", JSONObject().put("file_path", first("file_path", "path") ?: title ?: ""))
            "list_dir", "list_directory", "ls" -> to("list_dir", JSONObject().put("path", first("path", "dir", "directory") ?: title ?: "."))
            "MultiEdit" -> to("edit", editTarget(first("file_path")))
            "NotebookEdit" -> to("edit", editTarget(first("notebook_path", "file_path")))
            "Glob" -> to("glob", JSONObject().apply {
                put("pattern", first("pattern") ?: title ?: "")
                args.str("path")?.let { put("path", it) }
            })
            "Grep", "search" -> to("grep", JSONObject().apply {
                put("pattern", first("pattern", "query") ?: title ?: "")
                args.str("path")?.let { put("path", it) }
            })
            "WebFetch", "fetch" -> to("web_fetch", JSONObject().apply {
                put("url", first("url") ?: title ?: "")
                args.str("prompt")?.let { put("prompt", it) }
            })
            "WebSearch", "web_search" -> to("web_search", JSONObject().put("query", first("query") ?: title ?: ""))
            "Agent", "Task", "collab_agent", "spawn_agent", "subagent", "delegate_task", "agy_subagent" ->
                to("subagent", JSONObject(args.toString()).apply {
                    put("description", first("description", "nickname", "name") ?: title ?: "")
                    first("prompt", "message")?.let { put("prompt", it) }
                })
            "update_steps" -> AgentToolNormalized("", "{}", hidden = true)
            "TodoWrite" -> to("todo_write", JSONObject().apply {
                args.opt("todos")?.let { if (it != JSONObject.NULL) put("todos", it) }
            })
            "TaskCreate", "TaskUpdate", "TaskList", "TaskGet" -> AgentToolNormalized("", "{}", hidden = true)
            "AskUserQuestion" -> {
                val questions = JSONArray()
                val source = args.optJSONArray("questions") ?: JSONArray()
                for (index in 0 until source.length()) {
                    val item = source.optJSONObject(index) ?: JSONObject()
                    val copy = JSONObject(item.toString())
                    copy.put("id", "q$index")
                    questions.put(copy)
                }
                to("ask_user_question", JSONObject().put("questions", questions))
            }
            "Skill" -> to("skill", JSONObject().put("name", first("skill", "name") ?: title ?: ""))
            "view_image" -> to("read_image", JSONObject().put("path", first("path") ?: title ?: ""))
            "apply_patch" -> {
                val diffs = diffsOf(view?.optJSONArray("diffs"))
                if (diffs.size == 1 && diffs[0].oldText == null) {
                    to("write", JSONObject().put("file_path", diffs[0].path).put("content", diffs[0].newText))
                } else {
                    to("edit", editTarget(diffs.firstOrNull()?.path ?: title))
                }
            }
            "shell", "user_shell" -> {
                when {
                    display.contains("read") -> to("read", JSONObject().put("file_path", title ?: ""))
                    display.contains("grep") -> to("grep", JSONObject().put("pattern", title ?: ""))
                    display.contains("glob") -> to("glob", JSONObject().put("pattern", title ?: ""))
                    else -> {
                        val fromArray = args.optJSONArray("command")?.let { array ->
                            (0 until array.length()).mapNotNull { i -> array.optString(i).takeIf { s -> s.isNotEmpty() } }.joinToString(" ")
                        }?.takeIf { it.isNotEmpty() }
                        val command = fromArray ?: first("command")
                        val chosen = if (view?.str("card") == "terminal") title ?: command else command ?: title
                        to("bash", JSONObject().put("command", chosen ?: ""))
                    }
                }
            }
            else -> {
                val generic = name.isEmpty() || name.lowercase() in setOf("other", "tool", "unknown", "default", "acp_tool", "mcp_tool")
                val inferred = if (generic) inferToolName(args, view) else null
                if (inferred != null) {
                    normalize(inferred, args.toString(), view)
                } else if (args.length() == 0 && title != null) {
                    AgentToolNormalized(name, JSONObject().put("description", title).toString())
                } else {
                    AgentToolNormalized(name, args.toString())
                }
            }
        }
    }

    /** ACP 的通用 kind 是 other 时，按真实参数识别工具语义，不凭标题猜。 */
    private fun inferToolName(args: JSONObject, view: JSONObject?): String? {
        val hasCommand = args.str("command") != null || args.str("cmd") != null
        val path = args.str("file_path") ?: args.str("path")
        if (hasCommand) return "bash"
        if (args.has("subagent_type") || args.has("agent_type") && args.has("message")) return "subagent"
        if (path != null) {
            return when {
                args.has("old_string") || args.has("old_text") || args.has("new_string") || args.has("new_text") -> "edit"
                args.has("content") || args.has("file_text") -> "write"
                args.has("pattern") || args.has("query") -> "grep"
                view?.str("card") == "terminal" -> "bash"
                else -> if (view?.str("card") == "diff") "edit" else "read"
            }
        }
        if (args.str("pattern") != null) return "grep"
        if (args.str("query") != null) return "web_search"
        if (args.str("url") != null) return "web_fetch"
        return null
    }
}

internal data class AgentDiffHunk(val path: String, val oldText: String?, val newText: String)

internal fun diffsOf(array: JSONArray?): List<AgentDiffHunk> {
    if (array == null) return emptyList()
    val out = ArrayList<AgentDiffHunk>()
    for (index in 0 until array.length()) {
        val item = array.optJSONObject(index) ?: continue
        val path = item.str("path").orEmpty()
        val patch = item.str("patch")
        if (patch != null) {
            out += hunksOf(patch).map { (before, after) -> AgentDiffHunk(path, before, after) }
            continue
        }
        val newText = item.str("newText") ?: continue
        out += AgentDiffHunk(path, item.str("oldText"), newText)
    }
    return out
}

private fun hunksOf(patch: String): List<Pair<String?, String>> {
    val hunks = ArrayList<Pair<String?, String>>()
    var before = ArrayList<String>()
    var after = ArrayList<String>()
    var started = false
    fun flush() {
        if (started) hunks += (if (before.isEmpty()) null else before.joinToString("\n")) to after.joinToString("\n")
    }
    for (line in patch.split("\n")) {
        if (line.startsWith("@@")) {
            flush()
            before = ArrayList()
            after = ArrayList()
            started = true
            continue
        }
        if (line.startsWith("---") || line.startsWith("+++") || line.startsWith("\\")) continue
        started = true
        when {
            line.startsWith("+") -> after += line.substring(1)
            line.startsWith("-") -> before += line.substring(1)
            else -> {
                val text = if (line.startsWith(" ")) line.substring(1) else line
                before += text
                after += text
            }
        }
    }
    flush()
    return hunks
}

private enum class AgentToolStatus { STREAMING, RUNNING, AWAITING_APPROVAL, SUCCEEDED, DENIED, FAILED, INTERRUPTED }

private enum class SegmentKind { REASONING, TEXT }

private class AssistantSegment(
    val index: Int,
    val kind: SegmentKind,
    var text: String,
    val startedAt: Long,
    var endedAt: Long? = null,
)

private sealed class AgentRow {
    abstract var seq: Int
    /** 变更版本：行内容每次被修改都会更新，作为所属消息是否需要重建的依据。 */
    var version: Long = 0L

    class User(override var seq: Int, val id: String, val time: Long, val text: String, val images: List<String>, val anchor: String?) : AgentRow()
    class Assistant(override var seq: Int, val attemptId: String, var time: Long) : AgentRow() {
        val segments = ArrayList<AssistantSegment>()
        var segmentCount = 0
        var streaming: Boolean = true
        var interrupted: Boolean = false
        var model: String? = null
        /** 后端原生消息/轮次锚点，供原生分叉或回退定位；没有时保持 null。 */
        var anchor: String? = null

        fun closeReasoning(at: Long) {
            segments.lastOrNull()?.takeIf { it.kind == SegmentKind.REASONING && it.endedAt == null }?.endedAt = at
        }

        fun closeAll(at: Long) {
            segments.forEach { if (it.endedAt == null) it.endedAt = at }
        }
    }
    class Tool(override var seq: Int, val callId: String, val time: Long) : AgentRow() {
        var name: String = ""
        var argumentsJson: String = "{}"
        var status: AgentToolStatus = AgentToolStatus.RUNNING
        var resultText: String = ""
        var imageIds: List<String> = emptyList()
        var outputTruncated: Boolean = false
        var diff: FileDiff? = null
        var targetPath: String? = null
        var summary: String = ""
        var generationMs = 0L
        var startedAt: Long = time
        var endedAt: Long? = null
    }
    class Notice(override var seq: Int, val kind: String, var text: String) : AgentRow()
}

private class AgentTurn(val number: Int, var startSeq: Int, val startTime: Long) {
    var endSeq: Int? = null
    var endTime: Long? = null
    var endKind: String? = null
    var errorMessage: String? = null
    var hasContent: Boolean = false
    var inputTokens: Long? = null
    var outputTokens: Long? = null
    /** 变更版本：回合起止、结束原因或用量等影响输出的字段变化时更新。 */
    var version: Long = 0L
    val usageAttempts = HashSet<String>()
}

/**
 * 把外部 Agent 会话的事件流折叠成界面用的对话消息。
 * @param lane 是否为子代理自己的记录：子代理记录接收带 parentCallId 的 lane 事件；
 *   主对话会忽略这些 lane 事件，避免把子代理的回复和工具混进普通对话。
 */
class AgentTranscript(private val lane: Boolean = false) {
    private val order = ArrayList<String>()
    private val rows = LinkedHashMap<String, AgentRow>()
    private val attemptRow = HashMap<String, String>()
    private val toolRow = HashMap<String, String>()
    private val delegates = HashMap<String, AgentRow.Tool>()
    private val tools = HashMap<String, AgentRow.Tool>()
    private val approvals = LinkedHashMap<String, ApprovalRequest>()
    private val questions = LinkedHashMap<String, UserQuestionRequest>()
    private val noticeKeys = HashMap<String, String>()
    private val turns = LinkedHashMap<Int, AgentTurn>()
    private var cursor = 0
    private var openTurn: Int? = null
    /** 单调递增的版本时钟，供行/回合的脏标记使用。 */
    private var clock = 0L
    /** 无具体模型记录的助手回合沿用会话模型；模型回退值变化时递增，让这些回合重建。 */
    private var modelEpoch = 0L
    private var messagesDirty = true
    private var cachedMessages: List<ChatMessage> = emptyList()
    private val slotCache = HashMap<String, CachedSlot>()
    /** 最近构建出的内容块，按块 ID 复用未变化的实例，避免流式增量让整轮所有阶段重新入场。 */
    private val blockPool = HashMap<String, MessageContentBlock>()

    /** 一条输出消息的结构缓存键与内容签名：签名不变时直接复用上一次的消息实例。 */
    private data class CachedSlot(val signature: List<Long>, val message: ChatMessage)

    /** 第一遍分组得到的输出槽位；真正的内容构建延后到与缓存比对之后。 */
    private class Slot(
        val kind: Int,
        val key: String,
        val signature: List<Long>,
        val rowKeys: List<String>,
        val turn: AgentTurn? = null,
        val patched: Boolean = false,
    ) {
        fun patchedBy(extra: List<Long>): Slot = Slot(kind, key, signature + extra, rowKeys, turn, patched = true)
    }

    var status: String = "idle"
        private set
    var model: String? = null
        private set
    var title: String? = null
        private set
    var mode: String? = null
        private set
    var effort: String? = null
        private set
    var cwd: String? = null
        private set
    var contextUsed: Int? = null
        private set
    var contextMax: Int? = null
        private set
    var cost: AgentCost? = null
        private set
    var todos: List<AgentTodoItem> = emptyList()
        private set
    val unknownEventTypes = LinkedHashSet<String>()
    val pendingApprovals: List<ApprovalRequest> get() = approvals.values.toList()
    val pendingQuestions: List<UserQuestionRequest> get() = questions.values.toList()
    val running: Boolean get() = status == "running" || status == "requires-action"

    fun reset(events: List<JSONObject>) {
        clear()
        status = "idle"
        model = null
        title = null
        mode = null
        effort = null
        cwd = null
        contextUsed = null
        contextMax = null
        cost = null
        todos = emptyList()
        apply(events)
    }

    private fun clear() {
        order.clear()
        rows.clear()
        attemptRow.clear()
        toolRow.clear()
        tools.clear()
        delegates.clear()
        approvals.clear()
        questions.clear()
        noticeKeys.clear()
        turns.clear()
        cursor = 0
        openTurn = null
        clock = 0L
        modelEpoch = 0L
        messagesDirty = true
        cachedMessages = emptyList()
        slotCache.clear()
        blockPool.clear()
    }

    /** 接纳一批事件（attach 快照或通道推送）。 */
    fun apply(events: List<JSONObject>) {
        for (event in events) applyEvent(event)
    }

    fun applyEvent(event: JSONObject) {
        val type = event.str("type").orEmpty()
        // 带 parentCallId 的普通事件属于某个子代理 lane，不混入主对话；
        // subagent.* 生命周期与审批/提问的 settled 仍留在主记录里，用于主代理工具行与待处理请求校验。
        val keepInMain = type.startsWith("subagent.") || type == "permission.request" ||
            type == "question.request" || type == "permission.settled" || type == "question.settled"
        if (!lane && !keepInMain && event.str("parentCallId") != null) return
        // 任一事件都可能改变输出（含审批/提问挂载），统一标脏；未变化的回合仍由签名命中复用实例。
        messagesDirty = true
        when (type) {
            "session.ready" -> {
                event.str("model")?.let { if (model != it) { model = it; modelEpoch += 1 } }
                event.str("cwd")?.let { cwd = it }
                (event.str("permissionMode") ?: event.str("mode"))?.let { mode = it }
                event.str("effort")?.let { effort = it }
                val window = event.intOrNull("contextWindow")
                if (window != null) contextMax = window
                val ready = event.str("title")
                if (!ready.isNullOrEmpty()) title = ready
            }
            "session.title" -> event.str("title")?.takeIf { it.isNotBlank() }?.let { title = it }
            "session.cwd" -> event.str("cwd")?.let { cwd = it }
            "session.reset" -> {
                clear()
                contextUsed = null
                todos = emptyList()
            }
            "session.status" -> event.str("status")?.let { status = it }
            "model.changed" -> event.str("model")?.let { if (model != it) { model = it; modelEpoch += 1 } }
            "effort.changed" -> effort = event.str("effort")
            "mode.changed" -> event.str("modeId")?.let { mode = it } ?: event.str("mode")?.let { mode = it }
            "turn.start" -> {
                val number = event.intOrNull("turn") ?: ((turns.keys.maxOrNull() ?: 0) + 1)
                openTurn = number
                val turn = AgentTurn(number, ++cursor, timeOf(event))
                turns[number] = turn
                if (status == "idle") status = "running"
                touch(turn)
            }
            "turn.end" -> turnEnd(event)
            "user.message" -> userMessage(event)
            "assistant.attempt.start" -> {
                val row = rows[draft(event.str("attemptId").orEmpty())] as? AgentRow.Assistant
                if (row != null) {
                    row.time = timeOf(event)
                    event.str("model")?.let { row.model = it }
                    touch(row)
                }
            }
            "assistant.delta" -> delta(event)
            "assistant.message" -> assistantMessage(event)
            "assistant.attempt.end" -> {
                val attempt = event.str("attemptId").orEmpty()
                val key = attemptRow[attempt]
                val row = key?.let { rows[it] as? AgentRow.Assistant }
                if (row != null && event.str("outcome") != "committed" && row.streaming) {
                    if (event.str("outcome") in setOf("cancelled", "canceled", "aborted", "interrupted")) {
                        row.streaming = false
                        row.interrupted = true
                        row.closeAll(timeOf(event))
                        touch(row)
                    } else remove(key)
                    attemptRow.remove(attempt)
                }
            }
            "subagent.start", "subagent.progress", "subagent.end" -> delegate(event)
            "tool.call" -> toolCall(event)
            "tool.output" -> toolOutput(event)
            "tool.result" -> toolResult(event)
            "permission.request" -> permissionRequest(event.optJSONObject("request") ?: JSONObject())
            "permission.settled" -> permissionSettled(event)
            "question.request" -> questionRequest(event.optJSONObject("request") ?: JSONObject())
            "question.settled" -> event.str("requestId")?.let { questions.remove(it) }
            "todo.write" -> {
                val items = event.optJSONArray("items") ?: JSONArray()
                todos = (0 until items.length()).mapNotNull { index ->
                    val item = items.optJSONObject(index) ?: return@mapNotNull null
                    AgentTodoItem(item.str("content").orEmpty(), item.str("status") ?: "pending")
                }
            }
            "context.capacity" -> event.intOrNull("contextWindow")?.let { contextMax = it }
            "context.usage" -> {
                event.intOrNull("used")?.let { contextUsed = it }
                event.intOrNull("max")?.let { contextMax = it }
            }
            "usage" -> recordUsage(turnOf(event), event.optJSONObject("usage"), event.str("attemptId") ?: event.str("anchor"))
            "notice" -> {
                val text = event.str("text").orEmpty()
                when (event.str("level")) {
                    "error" -> notice("error", text, event.str("key"))
                    "warning" -> notice("warning", text, event.str("key"))
                    "info" -> notice("info", text, event.str("key"))
                    // 状态已恢复，撤销同一来源先前的提示。
                    "clear" -> event.str("key")?.let { remove(noticeKeys.remove(it)) }
                }
            }
            "compaction.start" -> notice("info", "正在压缩上下文", "compaction-start")
            "compaction.end" -> {
                val ok = event.optBoolean("ok", true)
                notice(if (ok) "info" else "error", if (ok) "已压缩上下文" else "压缩上下文失败", "compaction-end")
                event.intOrNull("postTokens")?.let { contextUsed = it }
            }
            "commands.changed", "pending.changed", "usage", "agent.message", "goal.change", "rate-limit",
            "task.start", "task.update", "task.output", "task.end", "tasks.snapshot" -> Unit
            else -> if (type.isNotEmpty()) unknownEventTypes += type
        }
    }

    // ── 会话与回合 ───────────────────────────────────────────────────────────

    private fun positionOf(event: JSONObject): Int {
        val backend = event.intOrNull("seq") ?: return ++cursor
        val scaled = backend * GAP
        if (scaled > cursor) cursor = scaled
        return scaled
    }

    private fun timeOf(event: JSONObject): Long = event.optLong("time", 0L).takeIf { it > 0 } ?: System.currentTimeMillis()

    private fun turnOf(event: JSONObject): AgentTurn? =
        turns[event.intOrNull("turn") ?: openTurn ?: return null]

    /** 记录行内容变化：更新版本并标脏，下一次 messages() 只重建受影响的消息。 */
    private fun touch(row: AgentRow) {
        row.version = ++clock
        messagesDirty = true
    }

    private fun touch(turn: AgentTurn?) {
        if (turn == null) return
        turn.version = ++clock
        messagesDirty = true
    }

    private fun put(key: String, row: AgentRow) {
        if (!rows.containsKey(key)) order += key
        rows[key] = row
        touch(row)
    }

    private fun remove(key: String?) {
        if (key == null) return
        if (rows.remove(key) != null) {
            order.remove(key)
            messagesDirty = true
        }
    }

    private fun notice(kind: String, text: String, key: String? = null) {
        val existing = key?.let { noticeKeys[it] }
        if (existing != null) {
            val row = rows[existing] as? AgentRow.Notice
            if (row != null) {
                row.text = text
                touch(row)
                return
            }
        }
        val seq = ++cursor
        val rowKey = "n$seq"
        if (key != null) noticeKeys[key] = rowKey
        put(rowKey, AgentRow.Notice(seq, kind, text))
    }

    private fun turnEnd(event: JSONObject) {
        if (status == "running" || status == "requires-action") status = "idle"
        val turn = turnOf(event)
        openTurn = null
        val endTime = timeOf(event)
        for (key in attemptRow.values.toList()) {
            val row = rows[key] as? AgentRow.Assistant ?: continue
            if (row.streaming) {
                row.streaming = false
                row.interrupted = true
            }
            row.closeAll(endTime)
            touch(row)
        }
        attemptRow.clear()
        val reason = event.optJSONObject("reason") ?: JSONObject()
        val kind = reason.str("kind") ?: "completed"
        val eventCost = event.optJSONObject("cost")
        if (eventCost != null) {
            val amount = eventCost.optDouble("amount", Double.NaN)
            if (!amount.isNaN()) cost = AgentCost(amount, eventCost.str("currency") ?: "USD", "")
        }
        when (kind) {
            "error" -> notice("error", reason.str("message").orEmpty())
            "interrupted", "aborted", "cancelled", "canceled" -> notice("interrupted", "")
            "blocked" -> notice("blocked", reason.str("detail").orEmpty())
            "other" -> notice("error", reason.str("label").orEmpty())
        }
        turn?.endSeq = ++cursor
        turn?.endTime = endTime
        turn?.endKind = kind
        turn?.errorMessage = reason.str("message")
        touch(turn)
    }

    // ── 消息 ─────────────────────────────────────────────────────────────────

    private fun userMessage(event: JSONObject) {
        val source = event.str("source") ?: "user"
        val seq = positionOf(event)
        val raw = event.str("text").orEmpty()
        val text = childRelayText(raw)?.let { "转发给子代理 · " + it } ?: raw
        when (source) {
            "injected", "goal", "notification", "compaction", "command-output" -> return
        }
        val id = event.str("clientMessageId") ?: event.str("id").orEmpty()
        val open = openTurn?.let { turns[it] }
        if (open != null && !open.hasContent) {
            open.startSeq = seq + 1
            touch(open)
        }
        val key = if (id.isNotEmpty()) "u:$id" else "u:#$seq"
        put(key, AgentRow.User(seq, id, timeOf(event), text, event.optJSONArray("images")?.objects()?.mapNotNull { it.str("id") }.orEmpty(), event.str("anchor")?.takeIf { it.isNotBlank() }))
    }

    private fun draft(attempt: String): String {
        attemptRow[attempt]?.let { return it }
        val key = "a:$attempt:$cursor"
        attemptRow[attempt] = key
        put(key, AgentRow.Assistant(++cursor, attempt, 0L))
        openTurn?.let { turns[it]?.hasContent = true }
        return key
    }

    private fun delta(event: JSONObject) {
        val delta = event.optJSONObject("delta") ?: JSONObject()
        val kind = delta.str("kind")
        if (kind == "tool-args") {
            streamingTool(delta.str("callId"), delta.str("name"), delta.str("partialJson").orEmpty(), timeOf(event))
            return
        }
        if (kind != "text" && kind != "reasoning") return
        val key = draft(event.str("attemptId").orEmpty())
        val row = rows[key] as? AgentRow.Assistant ?: return
        event.str("anchor")?.takeIf { it.isNotBlank() }?.let { anchor ->
            if (row.anchor != anchor) {
                row.anchor = anchor
                touch(row)
            }
        }
        if (!row.streaming) return
        val text = delta.str("text").orEmpty()
        if (text.isEmpty()) return
        val at = timeOf(event)
        val segmentKind = if (kind == "reasoning") SegmentKind.REASONING else SegmentKind.TEXT
        if (segmentKind == SegmentKind.TEXT) row.closeReasoning(at)
        val last = row.segments.lastOrNull()
        if (last != null && last.kind == segmentKind && (segmentKind == SegmentKind.TEXT || last.endedAt == null)) {
            last.text += text
        } else {
            row.segments += AssistantSegment(++row.segmentCount, segmentKind, text, at)
        }
        touch(row)
    }

    private fun assistantMessage(event: JSONObject) {
        val attempt = event.str("attemptId").orEmpty()
        val key = draft(attempt)
        val blocks = (event.optJSONArray("blocks") ?: JSONArray()).objects()
        val seq = positionOf(event)
        val row = rows[key] as? AgentRow.Assistant ?: return
        event.str("anchor")?.takeIf { it.isNotBlank() }?.let { row.anchor = it }
        val at = timeOf(event)
        val canonical = if (event.has("canonical")) event.optBoolean("canonical") else true
        val canonicalSegments = blocks.mapNotNull { block ->
            val text = block.str("text").orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            when (block.str("type")) {
                "reasoning" -> SegmentKind.REASONING to text
                "text" -> SegmentKind.TEXT to text
                else -> null
            }
        }
        if ((canonical || row.segments.isEmpty()) && canonicalSegments.isNotEmpty()) {
            val existing = row.segments.map { it.kind to it.text }
            if (existing != canonicalSegments) {
                row.segments.clear()
                row.segmentCount = 0
                canonicalSegments.forEach { (kind, text) ->
                    row.segments += AssistantSegment(++row.segmentCount, kind, text, at, at)
                }
            } else {
                // 增量内容与主机最终稿一致时保留原分段与开始时间，避免切换标识让稳定块重新入场。
                row.segments.forEachIndexed { index, segment -> segment.endedAt = at }
            }
        }
        row.closeAll(at)
        row.seq = seq
        row.time = at
        row.streaming = false
        row.interrupted = event.optBoolean("interrupted", false)
        row.model = event.str("model") ?: this.model
        recordUsage(turnOf(event), event.optJSONObject("usage"), attempt)
        touch(row)
    }

    private fun recordUsage(turn: AgentTurn?, usage: JSONObject?, attemptId: String?) {
        if (turn == null || usage == null) return
        val input = usage.longOrNull("input") ?: 0L
        val output = usage.longOrNull("output") ?: 0L
        val cacheRead = usage.longOrNull("cacheRead") ?: 0L
        val cacheWrite = usage.longOrNull("cacheWrite") ?: 0L
        if (input + output + cacheRead + cacheWrite <= 0L) return
        // 同一 attempt 的最终稿会覆盖流式阶段的估算；有独立 usage 事件时以事件为准。
        if (attemptId != null && !turn.usageAttempts.add(attemptId)) return
        turn.inputTokens = (turn.inputTokens ?: 0L) + input + cacheRead + cacheWrite
        turn.outputTokens = (turn.outputTokens ?: 0L) + output
        touch(turn)
    }

    private fun closeOpenReasoning(at: Long) {
        for (key in attemptRow.values) {
            val row = (rows[key] as? AgentRow.Assistant)?.takeIf { it.streaming } ?: continue
            row.closeReasoning(at)
            touch(row)
        }
    }

    // ── 工具 ─────────────────────────────────────────────────────────────────

    private fun streamingTool(callId: String?, name: String?, partial: String, at: Long) {
        if (callId == null || name == null) return
        val key = "tool:$callId"
        val existing = rows[key] as? AgentRow.Tool
        if (existing != null && existing.status != AgentToolStatus.STREAMING) return
        val normal = AgentToolNormalizer.normalize(name, partial, null)
        if (normal.hidden) return
        toolRow[callId] = key
        val row = existing ?: AgentRow.Tool(++cursor, callId, at).also { put(key, it) }
        if (existing == null) row.startedAt = at
        row.name = normal.name
        row.argumentsJson = normal.argumentsJson.takeIf { it != "{}" } ?: partial.take(MAX_ARGS_CHARS)
        row.status = AgentToolStatus.STREAMING
        val presentation = DshToolPresenter.describe(row.name, row.argumentsJson)
        row.summary = presentation.summary.ifBlank { partialCommand(partial).ifBlank { row.summary } }
        row.targetPath = presentation.targetPath ?: row.targetPath
        openTurn?.let { turns[it]?.hasContent = true }
        touch(row)
    }

    private fun delegate(event: JSONObject) {
        val id = event.str("agentId") ?: return
        val parent = event.str("parentCallId")
        val at = timeOf(event)
        val row = delegates[id] ?: parent?.let { tools[it] }?.takeIf {
            val previous = runCatching { JSONObject(it.argumentsJson).str("agentId") }.getOrNull()
            previous == null || previous == parent || previous == id
        } ?: run {
            val key = "delegate:$id"
            AgentRow.Tool(positionOf(event), key, at).also { put(key, it) }
        }
        delegates[id] = row
        row.name = "subagent"
        val args = runCatching { JSONObject(row.argumentsJson) }.getOrDefault(JSONObject())
        args.put("agentId", id)
        for (field in listOf("kind", "model", "description", "lastTool", "background", "parentAgentId")) {
            if (event.has(field) && !event.isNull(field) && event.optString(field).isNotBlank()) args.put(field, event.get(field))
        }
        event.str("summary")?.let { row.resultText = it.take(16000) }
        if (event.str("type") == "subagent.end") {
            row.endedAt = at
            args.put("ended", true)
            row.status = when (event.str("status")) {
                "completed", "succeeded", "success" -> AgentToolStatus.SUCCEEDED
                "cancelled", "canceled", "stopped" -> AgentToolStatus.INTERRUPTED
                else -> AgentToolStatus.FAILED
            }
        }
        row.argumentsJson = args.toString()
        touch(row)
    }

    private fun toolCall(event: JSONObject) {
        val callId = event.str("callId").orEmpty()
        val seq = positionOf(event)
        val at = timeOf(event)
        closeOpenReasoning(at)
        val key = "tool:$callId"
        val normal = AgentToolNormalizer.normalize(
            event.str("name").orEmpty(),
            event.str("argsJson") ?: "{}",
            event.optJSONObject("presentation"),
        )
        if (normal.hidden) {
            remove(key)
            return
        }
        toolRow[callId] = key
        turns[event.intOrNull("turn") ?: openTurn]?.hasContent = true
        val pending = approvals.values.firstOrNull { it.callId == callId }
        val row = rows[key] as? AgentRow.Tool ?: AgentRow.Tool(seq, callId, at).also { put(key, it) }
        row.seq = seq
        if (row.status == AgentToolStatus.STREAMING && row.startedAt > 0L) {
            row.generationMs = (at - row.startedAt).coerceAtLeast(0L)
            row.startedAt = at
        } else if (row.startedAt <= 0L) row.startedAt = at
        row.name = normal.name
        row.argumentsJson = normal.argumentsJson
        val presentation = DshToolPresenter.describe(normal.name, normal.argumentsJson)
        row.summary = presentation.summary.ifBlank { row.summary }
        row.targetPath = presentation.targetPath
        if (row.diff == null) row.diff = presentation.diff
        row.status = if (pending != null) AgentToolStatus.AWAITING_APPROVAL else AgentToolStatus.RUNNING
        tools[callId] = row
        touch(row)
    }

    private fun toolOutput(event: JSONObject) {
        val row = event.str("callId")?.let { tools[it] } ?: return
        if (row.status != AgentToolStatus.RUNNING) return
        val combined = row.resultText + event.str("text").orEmpty()
        if (combined.length > MAX_OUTPUT_CHARS) {
            row.resultText = combined.takeLast(MAX_OUTPUT_CHARS)
            row.outputTruncated = true
        } else {
            row.resultText = combined
        }
        touch(row)
    }

    private fun toolResult(event: JSONObject) {
        val callId = event.str("callId")
        val failed = event.optBoolean("isError", false)
        val row = callId?.let { tools[it] } ?: return
        row.imageIds = event.optJSONArray("images")?.objects()?.mapNotNull { it.str("id") }.orEmpty()
        touch(row)
        if (row.name == "subagent" && !failed) {
            val args = runCatching { JSONObject(row.argumentsJson) }.getOrNull()
            if (args?.optBoolean("ended") == true || args?.optBoolean("background") == true && args.has("agentId")) return
        }
        row.endedAt = timeOf(event)
        val raw = (if (failed) event.str("errorText") else event.str("text")) ?: event.str("text").orEmpty()
        val interrupted = failed && isInterrupted(raw)
        row.status = when {
            !failed -> AgentToolStatus.SUCCEEDED
            row.status == AgentToolStatus.DENIED -> AgentToolStatus.DENIED
            interrupted -> AgentToolStatus.INTERRUPTED
            else -> AgentToolStatus.FAILED
        }
        val view = event.optJSONObject("presentation")
        val diffs = diffsOf(if (view?.str("card") == "diff") view.optJSONArray("diffs") else event.optJSONObject("structured")?.optJSONArray("diffs"))
        if (diffs.isNotEmpty()) {
            val first = diffs.first()
            row.diff = LineDiff.compute(first.path.ifEmpty { row.targetPath ?: "file" }, first.oldText.orEmpty(), first.newText)
            row.targetPath = first.path.ifEmpty { row.targetPath }
        }
        val output = when (view?.str("card")) {
            "terminal" -> {
                val output = view.str("output") ?: raw
                val exit = view.intOrNull("exitCode")
                val signal = view.str("signal")
                output + when {
                    exit != null && exit != 0 -> "\n[exit $exit]"
                    signal != null -> "\n[$signal]"
                    else -> ""
                }
            }
            else -> raw
        }
        val finalOutput = when {
            output.isBlank() -> row.resultText
            failed && row.resultText.isNotBlank() && !output.contains(row.resultText) && !row.resultText.contains(output) ->
                row.resultText + "\n" + output
            else -> output
        }
        if (finalOutput.length > MAX_OUTPUT_CHARS) {
            row.resultText = finalOutput.takeLast(MAX_OUTPUT_CHARS)
            row.outputTruncated = true
        } else {
            row.resultText = finalOutput
        }
        touch(row)
    }

    private fun isInterrupted(message: String): Boolean {
        val value = message.trim().lowercase()
        return value in setOf("interrupted", "aborted", "cancelled", "canceled", "codex-interrupted", "codex-tool-unfinished") ||
            value.contains("interrupted") || value.contains("aborted") || value.contains("cancelled")
    }

    // ── 审批与提问 ───────────────────────────────────────────────────────────

    private fun permissionRequest(request: JSONObject) {
        val requestId = request.str("requestId").orEmpty()
        val callId = request.str("callId")
        val tool = callId?.let { tools[it] }
        val input = request.optJSONObject("input") ?: JSONObject()
        val normal = AgentToolNormalizer.normalize(request.str("toolName") ?: "tool", input.toString(), null)
        val approval = ApprovalRequest(
            eventId = requestId,
            sessionId = "",
            toolName = tool?.name ?: normal.name,
            callId = callId,
            reason = request.str("description") ?: request.str("reason"),
            displayReason = emptyMap(),
            raw = JSONObject(request.toString()).apply { put("arguments", tool?.argumentsJson ?: normal.argumentsJson) },
        )
        approvals[requestId] = approval
        tool?.let {
            it.status = AgentToolStatus.AWAITING_APPROVAL
            touch(it)
        }
    }

    private fun permissionSettled(event: JSONObject) {
        val requestId = event.str("requestId").orEmpty()
        val approval = approvals.remove(requestId) ?: return
        val outcome = event.str("outcome")
        approval.callId?.let { tools[it] }?.let { tool ->
            if (tool.status == AgentToolStatus.AWAITING_APPROVAL) {
                tool.status = when (outcome) {
                    "rejected", "denied" -> AgentToolStatus.DENIED
                    "cancelled", "canceled", "interrupted" -> AgentToolStatus.INTERRUPTED
                    else -> AgentToolStatus.RUNNING
                }
                touch(tool)
            }
        }
    }

    private fun questionRequest(request: JSONObject) {
        val requestId = request.str("requestId").orEmpty()
        val raw = (request.optJSONArray("questions") ?: JSONArray()).objects()
        val list = raw.mapIndexed { index, item ->
            val options = (item.optJSONArray("options") ?: JSONArray()).objects().map { option ->
                QuestionOption(option.str("label").orEmpty(), option.str("description"))
            }
            UserQuestion(
                id = "q$index",
                question = item.str("question").orEmpty(),
                detail = item.str("detail"),
                header = item.str("header"),
                options = options,
                multiSelect = item.optBoolean("multiSelect", false),
                intent = item.optJSONObject("intent"),
            )
        }
        questions[requestId] = UserQuestionRequest(
            eventId = requestId,
            sessionId = "",
            questions = list,
            waitCallId = null,
            timed = false,
            raw = request,
        )
    }

    // ── 输出 ─────────────────────────────────────────────────────────────────

    /**
     * 输出当前对话消息。按回合缓存：先只读元数据分组并比对行/回合版本，未变化的回合直接复用上一次的
     * ChatMessage 实例，只重建受影响回合；同一回合内未变化的块也通过 [blockPool] 复用。
     */
    fun messages(): List<ChatMessage> {
        if (!messagesDirty) return cachedMessages
        // 第一遍：只按元数据分组和计算签名，不构造任何块。
        val raw = ArrayList<Slot>()
        val groupKeys = ArrayList<String>()
        var groupTurn: AgentTurn? = null

        fun flush() {
            if (groupKeys.isEmpty()) return
            val keys = groupKeys.toList()
            val signature = ArrayList<Long>(keys.size + 2)
            keys.forEach { key -> signature += rows[key]?.version ?: -1L }
            signature += groupTurn?.version ?: -1L
            // 未记录具体模型的回合沿用会话级模型；模型回退值变化时这些回合需要重建。
            signature += modelEpoch
            raw += Slot(KIND_GROUP, "a|" + keys.joinToString(",") + "|" + (groupTurn?.number ?: -1), signature, keys, groupTurn)
            groupKeys.clear()
            groupTurn = null
        }

        for (key in order) {
            val row = rows[key] ?: continue
            when (row) {
                is AgentRow.User -> {
                    flush()
                    raw += Slot(KIND_USER, "u|$key", listOf(row.version), listOf(key))
                }
                is AgentRow.Notice -> {
                    flush()
                    raw += Slot(KIND_NOTICE, "n|$key", listOf(row.version), listOf(key))
                }
                else -> {
                    val turn = turnFor(row.seq)
                    if (groupKeys.isNotEmpty() && turn !== groupTurn) flush()
                    groupTurn = turn
                    groupKeys += key
                }
            }
        }
        flush()

        // interrupted 通知保持旧语义：把紧邻的上一条助手角色消息标为中断，自身不单独成条。
        val folded = ArrayList<Slot>(raw.size)
        for (slot in raw) {
            val notice = if (slot.kind == KIND_NOTICE) rows[slot.rowKeys[0]] as? AgentRow.Notice else null
            if (notice != null && notice.kind == "interrupted" && folded.isNotEmpty() &&
                roleOfSlot(folded.last()) == MessageRole.ASSISTANT
            ) {
                folded[folded.lastIndex] = folded.last().patchedBy(slot.signature)
                continue
            }
            folded += slot
        }

        // 第二遍：签名未变的槽位直接复用实例，只有真正变化的回合才重建消息与块。
        val out = ArrayList<ChatMessage>(folded.size)
        val nextCache = HashMap<String, CachedSlot>(folded.size * 2)
        for (slot in folded) {
            val cached = slotCache[slot.key]
            val message = if (cached != null && cached.signature == slot.signature) cached.message else buildSlot(slot)
            nextCache[slot.key] = CachedSlot(slot.signature, message)
            out += message
        }
        slotCache.clear()
        slotCache.putAll(nextCache)
        // 挂载审批与提问只复制受影响的消息，其余实例保持不变。
        attachPendingApprovals(out)
        attachQuestions(out)
        cachedMessages = out
        messagesDirty = false
        return out
    }

    private fun roleOfSlot(slot: Slot): MessageRole =
        if (slot.kind == KIND_USER) MessageRole.USER else MessageRole.ASSISTANT

    private fun buildSlot(slot: Slot): ChatMessage {
        val base = when (slot.kind) {
            KIND_USER -> {
                val row = rows[slot.rowKeys[0]] as AgentRow.User
                ChatMessage(
                    id = if (row.id.isNotEmpty()) "u:${row.id}" else "u${row.seq}",
                    role = MessageRole.USER,
                    content = row.text,
                    imageIds = row.images,
                    clientMessageId = row.id,
                    nativeAnchor = row.anchor,
                    createdAt = row.time,
                )
            }
            KIND_NOTICE -> {
                val row = rows[slot.rowKeys[0]] as AgentRow.Notice
                ChatMessage(
                    interrupted = row.kind == "interrupted",
                    id = "n${row.seq}",
                    role = MessageRole.ASSISTANT,
                    content = row.text,
                    streaming = false,
                    createdAt = 0L,
                )
            }
            else -> buildAssistantMessage(slot.rowKeys.mapNotNull { rows[it] }, slot.turn)
        }
        return if (slot.patched) base.copy(interrupted = true, streaming = false) else base
    }

    /** 复用上次构建出的相同内容块实例；内容变化时才返回新块。 */
    private fun reuseBlock(block: MessageContentBlock): MessageContentBlock =
        blockPool[block.id]?.takeIf { it == block } ?: block

    private fun turnFor(seq: Int): AgentTurn? {
        var best: AgentTurn? = null
        for (turn in turns.values) {
            val end = turn.endSeq
            if (seq >= turn.startSeq && (end == null || seq <= end)) return turn
            if (turn.startSeq <= seq) best = turn
        }
        return best
    }

    private fun buildAssistantMessage(rowsInGroup: List<AgentRow>, turn: AgentTurn?): ChatMessage {
        val blocks = ArrayList<MessageContentBlock>()
        var modelId: String? = null
        var streaming = false
        for (row in rowsInGroup) {
            when (row) {
                is AgentRow.Assistant -> {
                    row.segments.forEachIndexed { position, segment ->
                        if (segment.text.isBlank()) return@forEachIndexed
                        if (segment.kind == SegmentKind.REASONING) {
                            val running = row.streaming && turn?.endSeq == null &&
                                segment === row.segments.lastOrNull() && segment.endedAt == null
                            val duration = segment.endedAt?.let { end ->
                                if (segment.startedAt > 0L) (end - segment.startedAt).coerceAtLeast(0L) else 0L
                            } ?: 0L
                            blocks += reuseBlock(ReasoningBlock(
                                id = "r:${row.attemptId}:${segment.index}",
                                text = segment.text,
                                durationMs = duration,
                                running = running,
                                startedAtMs = if (running) segment.startedAt else 0L,
                            ))
                        } else {
                            blocks += reuseBlock(TextBlock("t:${row.attemptId}:${segment.index}", segment.text))
                        }
                    }
                    row.model?.let { modelId = it }
                    if (row.streaming) streaming = true
                }
                is AgentRow.Tool -> {
                    val status = when (row.status) {
                        AgentToolStatus.STREAMING, AgentToolStatus.RUNNING -> ToolCallStatus.RUNNING
                        AgentToolStatus.AWAITING_APPROVAL -> ToolCallStatus.WAITING_APPROVAL
                        AgentToolStatus.SUCCEEDED -> ToolCallStatus.SUCCESS
                        AgentToolStatus.DENIED -> ToolCallStatus.DENIED
                        AgentToolStatus.FAILED -> ToolCallStatus.FAILED
                        AgentToolStatus.INTERRUPTED -> ToolCallStatus.INTERRUPTED
                    }
                    val tool = ToolCallState(
                        id = row.callId,
                        name = row.name,
                        argumentsJson = row.argumentsJson.take(MAX_ARGS_CHARS),
                        status = status,
                        summary = row.summary,
                        result = row.resultText,
                        resultTruncated = row.outputTruncated,
                        imageIds = row.imageIds,
                        diff = row.diff,
                        targetPath = row.targetPath,
                        durationMs = row.endedAt?.let { end ->
                            if (row.startedAt > 0L) (end - row.startedAt).coerceAtLeast(0L) else 0L
                        } ?: 0L,
                        generating = row.status == AgentToolStatus.STREAMING,
                        generationMs = row.generationMs,
                        startedAtMs = row.startedAt,
                        endedAtMs = row.endedAt ?: 0L,
                    )
                    blocks += reuseBlock(ToolCallBlock("tool:${row.callId}", tool))
                }
                else -> Unit
            }
        }
        // 本轮新建/复用的块进入对象池，后续重建时相同内容可继续复用。
        for (block in blocks) blockPool[block.id] = block
        val ended = turn?.endSeq != null
        val duration = if (ended && turn?.endTime != null) (turn.endTime!! - turn.startTime).coerceAtLeast(0L) else 0L
        val error = when (turn?.endKind) {
            "error" -> turn.errorMessage ?: "本轮执行失败"
            "blocked" -> turn.errorMessage ?: "本轮被阻止"
            else -> null
        }
        val textBlocks = blocks.filterIsInstance<TextBlock>()
        val reasoningBlocks = blocks.filterIsInstance<ReasoningBlock>()
        val tools = blocks.filterIsInstance<ToolCallBlock>().map { it.tool }
        val nativeAnchor = rowsInGroup.asReversed().firstNotNullOfOrNull { (it as? AgentRow.Assistant)?.anchor }
        return ChatMessage(
            id = "turn-${turn?.number ?: rowsInGroup.firstOrNull()?.seq ?: 0}",
            role = MessageRole.ASSISTANT,
            content = textBlocks.joinToString("\n\n") { it.text },
            thinking = reasoningBlocks.joinToString("\n\n") { it.text },
            thinkingDurationMs = reasoningBlocks.sumOf { it.durationMs },
            thinkingRunning = reasoningBlocks.any { it.running },
            toolCalls = tools,
            blocks = blocks,
            streaming = streaming && !ended,
            interrupted = turn?.endKind in setOf("interrupted", "aborted", "cancelled", "canceled") ||
                (turn?.endKind == null && (rowsInGroup.lastOrNull() as? AgentRow.Assistant)?.interrupted == true),
            error = error,
            modelId = modelId ?: model.orEmpty(),
            createdAt = turn?.startTime ?: 0L,
            durationMs = duration,
            inputTokens = turn?.inputTokens,
            outputTokens = turn?.outputTokens,
            nativeAnchor = nativeAnchor,
        )
    }

    private fun attachPendingApprovals(messages: MutableList<ChatMessage>) {
        for (approval in approvals.values) {
            // 子代理的审批由 SubagentManager 按 request.agentId 单独展示（授权优先），不挂到主对话消息上。
            if (approval.raw.str("agentId") != null) continue
            val index = messages.indexOfLast { message ->
                message.role == MessageRole.ASSISTANT &&
                    (approval.callId == null || message.toolCalls.any { it.id == approval.callId })
            }
            if (index < 0) continue
            val message = messages[index]
            val tool = approval.callId?.let { id -> message.toolCalls.firstOrNull { it.id == id } }
            val gate = SafetyGateState(
                id = approval.eventId,
                toolCallId = approval.callId.orEmpty(),
                toolName = approval.toolName,
                targetPath = tool?.targetPath.orEmpty(),
                reason = approval.reason ?: approval.describe("zh"),
                diff = tool?.diff,
                status = GateStatus.PENDING,
            )
            messages[index] = message.copy(
                safetyGate = gate,
                toolCalls = if (approval.callId == null) message.toolCalls else message.toolCalls.map {
                    if (it.id == approval.callId) it.copy(status = ToolCallStatus.WAITING_APPROVAL) else it
                },
                blocks = if (approval.callId == null) message.blocks else message.blocks.map { block ->
                    if (block is ToolCallBlock && block.tool.id == approval.callId) {
                        block.copy(tool = block.tool.copy(status = ToolCallStatus.WAITING_APPROVAL))
                    } else block
                },
            )
        }
    }

    private fun attachQuestions(messages: MutableList<ChatMessage>) {
        // 子代理提问按 request.agentId 或不在主对话里的 callId 识别，不挂到主对话最后一条助手消息上。
        val request = questions.values.firstOrNull { request ->
            if (request.raw.str("agentId") != null) return@firstOrNull false
            val callId = request.raw.str("callId")
            callId == null || messages.any { message -> message.toolCalls.any { it.id == callId } }
        } ?: return
        val question = request.questions.firstOrNull() ?: return
        val gate = QuestionGateState(
            eventId = request.eventId,
            sessionId = request.sessionId,
            question = question.question,
            detail = question.detail,
            options = question.options.map { QuestionOptionState(it.label, it.description) },
            status = GateStatus.PENDING,
        )
        val index = messages.indexOfLast { it.role == MessageRole.ASSISTANT }
        if (index >= 0) {
            messages[index] = messages[index].copy(questionGate = gate)
        } else {
            messages += ChatMessage(
                id = "question-${request.eventId}",
                role = MessageRole.ASSISTANT,
                questionGate = gate,
                streaming = false,
            )
        }
    }

    private companion object {
        const val GAP = 1024
        const val MAX_OUTPUT_CHARS = 64_000
        const val MAX_ARGS_CHARS = 256_000
        const val KIND_USER = 0
        const val KIND_GROUP = 1
        const val KIND_NOTICE = 2
    }
}

private fun JSONObject.intOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.longOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key).takeIf { it >= 0L } else null
