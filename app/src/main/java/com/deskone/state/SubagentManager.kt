package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.QuestionOptionState
import com.deskone.core.model.SafetyGateState
import com.deskone.dsh.AgentSubagentHistoryPage
import com.deskone.dsh.AgentSubagentWindow
import com.deskone.dsh.AgentTranscript
import com.deskone.dsh.DshToolPresenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * 子代理管理的轻量状态机（不持协程、不直接碰网络）：
 * - 从主事件流里的 `subagent.start / progress / end`（真实协议）维护子代理名册、状态、用量与时间；
 * - 把带 `parentCallId` 的 lane 事件折叠到子代理自己的 [AgentTranscript]，不混入主对话；
 * - 按 `request.agentId`（缺失时按 lane 工具调用 id 反查）收集子代理待审批/待提问，供界面“授权优先”展示；
 * - 保存每个子代理已加载的历史页（subagent-history），切换视图、子代理结束或窗口重置后仍保留。
 *
 * 网络操作（subagent-stop / subagent-history）和协程由 [AgentChatController] 发起，结果回调到这里推进状态。
 */
internal class SubagentManager {
    /** 停止单个子代理的请求结果（由 AgentChatController 在协程里回填）。 */
    internal data class HistoryRequest(val agentId: String, val window: AgentSubagentWindow?, val generation: Long)

    private class PendingApproval(val agentId: String, val laneId: String?, val gate: SafetyGateState, val createdAtMs: Long)
    private class PendingQuestion(val agentId: String, val laneId: String?, val gate: QuestionGateState, val createdAtMs: Long)

    /** 一个子代理已加载的历史页与翻页游标；按 agentId 保存，重置窗口时保留。 */
    private class SavedHistory {
        val events = ArrayList<JSONObject>()
        var messages: List<ChatMessage> = emptyList()
        var loaded = false
        var hasOlder = false
        var skippedFromStart = 0
        var sourceCursor: String? = null
        var loading = false
        var error: String? = null
        var generation = 0L
    }

    /** 一个子代理 lane：live 事件折叠记录 + 从协议事件读到的名册字段。 */
    private class Lane(val laneId: String, var agentId: String) {
        var parentAgentId: String? = null
        var depth: Int = 1
        var description: String = ""
        var kind: String? = null
        var model: String? = null
        var background: Boolean = false
        var status: SubagentStatus = SubagentStatus.RUNNING
        var summary: String? = null
        var lastTool: String? = null
        var tokens: Long? = null
        var toolUses: Int? = null
        var durationMs: Long? = null
        var startedAtMs: Long = 0L
        var endedAtMs: Long = 0L
        var lastActivityMs: Long = 0L
        /** 是否见过 subagent.start / progress / end；仅由 lane 普通事件创建时是占位 lane。 */
        var lifecycleSeen: Boolean = false
        /** 父工具调用结果先把 lane 置为结束；之后若又收到 progress 则恢复运行态（后台子代理）。 */
        var endedByToolResult: Boolean = false
        val transcript = AgentTranscript(lane = true)
    }

    private class ThreadLanes {
        /** laneId（父工具的 callId，Claude 也可能退化为 agentId）→ lane。 */
        val lanes = LinkedHashMap<String, Lane>()
        /** agentId → laneId。 */
        val laneByAgent = HashMap<String, String>()
        /** 子代理 lane 内工具调用 callId → laneId：用于审批/提问缺少 request.agentId 时反查归属。 */
        val toolCallLane = HashMap<String, String>()
        val saved = HashMap<String, SavedHistory>()
        val pendingApprovals = LinkedHashMap<String, PendingApproval>()
        val pendingQuestions = LinkedHashMap<String, PendingQuestion>()
        val stopping = HashSet<String>()
        var selectedAgentId: String? = null
        var notice: String? = null
    }

    private val lock = Any()
    private val threads = HashMap<String, ThreadLanes>()
    private val _states = MutableStateFlow<Map<String, ThreadSubagentState>>(emptyMap())
    val states: StateFlow<Map<String, ThreadSubagentState>> = _states.asStateFlow()

    // ── 事件输入 ──────────────────────────────────────────────────────────────

    /** 增量应用一批通道推送事件；只有真正影响子代理的事件才更新状态。 */
    fun applyEvents(threadId: String, events: List<JSONObject>) {
        if (events.isEmpty()) return
        synchronized(lock) {
            val thread = threads.getOrPut(threadId) { ThreadLanes() }
            var changed = false
            for (event in events) if (applyEvent(thread, event)) changed = true
            if (changed) publishLocked(threadId)
        }
    }

    /**
     * 用新的主事件窗口重建 live lane（attach / 重连 / loadOlderHistory 后调用）：
     * 保留已加载的历史页、选中项与窗口外仍有记录的旧子代理，避免历史丢失。
     */
    fun reset(threadId: String, events: List<JSONObject>) {
        synchronized(lock) {
            val previous = threads[threadId]
            val fresh = ThreadLanes()
            fresh.selectedAgentId = previous?.selectedAgentId
            fresh.notice = previous?.notice
            if (previous != null) fresh.saved.putAll(previous.saved)
            threads[threadId] = fresh
            for (event in events) applyEvent(fresh, event)
            if (previous != null) {
                for ((laneId, old) in previous.lanes) {
                    val current = fresh.lanes[laneId]
                    if (current != null) {
                        mergeRetained(current, old)
                        continue
                    }
                    if (fresh.laneByAgent.containsKey(old.agentId)) continue
                    fresh.lanes[laneId] = old
                    fresh.laneByAgent[old.agentId] = laneId
                }
                for ((agentId, laneId) in previous.laneByAgent) {
                    if (!fresh.laneByAgent.containsKey(agentId) && fresh.lanes.containsKey(laneId)) {
                        fresh.laneByAgent[agentId] = laneId
                    }
                }
            }
            fresh.selectedAgentId = fresh.selectedAgentId?.takeIf { id -> fresh.lanes.values.any { it.agentId == id } }
            publishLocked(threadId)
        }
    }

    /** 会话在主机侧关闭：仍标记运行中的子代理改为待核对，清理待处理授权，保留记录。 */
    fun onClosed(threadId: String) {
        synchronized(lock) {
            val thread = threads[threadId] ?: return
            val now = System.currentTimeMillis()
            thread.lanes.values.forEach { lane ->
                if (lane.status == SubagentStatus.RUNNING) {
                    lane.status = SubagentStatus.UNKNOWN
                    lane.endedAtMs = now
                    lane.endedByToolResult = false
                }
            }
            thread.pendingApprovals.clear()
            thread.pendingQuestions.clear()
            thread.stopping.clear()
            publishLocked(threadId)
        }
    }

    /** 线程回退/归档/草稿释放：丢弃该线程全部子代理状态。 */
    fun clearThread(threadId: String) {
        synchronized(lock) {
            threads.remove(threadId)
            _states.update { it - threadId }
        }
    }

    /** 与主机会话断开：丢弃全部子代理状态（重连后由 attach 事件窗口重建）。 */
    fun clearAll() {
        synchronized(lock) {
            threads.clear()
            _states.value = emptyMap()
        }
    }

    private fun applyEvent(thread: ThreadLanes, event: JSONObject): Boolean {
        val type = jsonStr(event, "type") ?: return false
        return when (type) {
            "tool.call" -> {
                val parent = jsonStr(event, "parentCallId")
                if (parent != null) return routeToLane(thread, parent, event)
                if (jsonStr(event, "name") != "agy_subagent") return false
                val call = jsonStr(event, "callId") ?: return false
                val args = runCatching { JSONObject(event.optString("argsJson")) }.getOrNull()
                val description = listOf("description", "task", "prompt", "message").firstNotNullOfOrNull {
                    args?.optString(it)?.takeIf(String::isNotBlank)
                } ?: event.optJSONObject("presentation")?.optString("title")
                subagentStart(thread, JSONObject().put("agentId", "agy:$call").put("parentCallId", call)
                    .put("description", description).put("kind", "Antigravity").put("time", timeOf(event)))
                true
            }
            "subagent.start" -> { subagentStart(thread, event); true }
            "subagent.progress" -> subagentProgress(thread, event)
            "subagent.end" -> subagentEnd(thread, event)
            "permission.request" -> registerPendingApproval(thread, event)
            "question.request" -> registerPendingQuestion(thread, event)
            "permission.settled", "question.settled" -> {
                val requestId = jsonStr(event, "requestId") ?: return false
                (thread.pendingApprovals.remove(requestId) != null) or (thread.pendingQuestions.remove(requestId) != null)
            }
            "tool.result" -> {
                val parent = jsonStr(event, "parentCallId")
                if (parent == null) toolResultSettled(thread, event) else routeToLane(thread, parent, event)
            }
            else -> {
                val parent = jsonStr(event, "parentCallId") ?: return false
                if (type.startsWith("subagent.")) return false
                routeToLane(thread, parent, event)
            }
        }
    }

    /** 把带 parentCallId 的 lane 事件折叠进子代理自己的记录；返回 true 表示有改动。 */
    private fun routeToLane(thread: ThreadLanes, parentCallId: String, event: JSONObject): Boolean {
        val lane = laneForLaneId(thread, parentCallId, event)
        if (lane.startedAtMs == 0L) lane.startedAtMs = timeOf(event)
        when (jsonStr(event, "type")) {
            "assistant.attempt.start", "assistant.delta", "tool.call", "tool.progress", "tool.output", "turn.start" ->
                resumeLane(lane, event)
        }
        if (jsonStr(event, "type") == "tool.call") {
            jsonStr(event, "callId")?.let { thread.toolCallLane[it] = lane.laneId }
        }
        lane.transcript.applyEvent(event)
        return true
    }

    private fun subagentStart(thread: ThreadLanes, event: JSONObject) {
        val agentId = jsonStr(event, "agentId") ?: return
        val parentCallId = jsonStr(event, "parentCallId")
        val previousLaneId = thread.laneByAgent[agentId]
        val laneId = parentCallId ?: previousLaneId ?: agentId
        val lane = thread.lanes.getOrPut(laneId) { Lane(laneId, agentId) }
        if (lane.agentId != agentId) {
            thread.laneByAgent[lane.agentId] = lane.laneId
            lane.agentId = agentId
        }
        thread.laneByAgent[agentId] = laneId
        lane.lifecycleSeen = true
        jsonStr(event, "parentAgentId")?.let { lane.parentAgentId = it }
        jsonInt(event, "depth")?.takeIf { it > 0 }?.let { lane.depth = it }
        jsonStr(event, "description")?.takeIf { it.isNotBlank() }?.let { lane.description = it }
        jsonStr(event, "kind")?.let { lane.kind = it }
        jsonStr(event, "model")?.let { lane.model = it }
        if (event.has("background") && !event.isNull("background")) lane.background = event.optBoolean("background", lane.background)
        jsonStr(event, "summary")?.let { lane.summary = it }
        lane.status = SubagentStatus.RUNNING
        lane.endedByToolResult = false
        lane.endedAtMs = 0L
        val at = timeOf(event)
        if (lane.startedAtMs == 0L) lane.startedAtMs = at
    }

    /** 同一子代理可以继续接收任务，后续执行不一定再发 start。 */
    private fun resumeLane(lane: Lane, event: JSONObject) {
        val time = jsonLong(event, "time")
        if (time != null && time < lane.endedAtMs) return
        if (time != null) lane.lastActivityMs = maxOf(lane.lastActivityMs, time)
        if (lane.status == SubagentStatus.RUNNING) return
        if (!lane.endedByToolResult) {
            lane.startedAtMs = timeOf(event)
            lane.durationMs = null
            lane.summary = null
            lane.lastTool = null
        }
        lane.lifecycleSeen = true
        lane.status = SubagentStatus.RUNNING
        lane.endedAtMs = 0L
        lane.endedByToolResult = false
    }

    private fun subagentProgress(thread: ThreadLanes, event: JSONObject): Boolean {
        val agentId = jsonStr(event, "agentId") ?: return false
        val lane = laneForAgentOrCreate(thread, agentId)
        lane.lifecycleSeen = true
        if (lane.startedAtMs == 0L) lane.startedAtMs = timeOf(event)
        // 单独补报的 token 数量不能把已结束的任务重新点亮。
        val usageOnly = event.has("usage") && !event.has("summary") && !event.has("lastTool")
        if (!usageOnly || lane.endedByToolResult) resumeLane(lane, event)
        jsonStr(event, "summary")?.let { lane.summary = it }
        jsonStr(event, "lastTool")?.let { lane.lastTool = it }
        event.optJSONObject("usage")?.let { applyUsage(lane, it) }
        return true
    }

    private fun subagentEnd(thread: ThreadLanes, event: JSONObject): Boolean {
        val agentId = jsonStr(event, "agentId") ?: return false
        val lane = laneForAgentOrCreate(thread, agentId)
        lane.lifecycleSeen = true
        if ((jsonLong(event, "time") ?: Long.MAX_VALUE) < lane.lastActivityMs) return false
        lane.status = subagentStatusOf(jsonStr(event, "status"))
        lane.endedByToolResult = false
        jsonStr(event, "summary")?.let { lane.summary = it }
        event.optJSONObject("usage")?.let { applyUsage(lane, it) }
        lane.endedAtMs = timeOf(event)
        if (lane.startedAtMs == 0L) lane.startedAtMs = lane.endedAtMs
        return true
    }

    /** 父工具结果兜底结束前台子代理；后台子代理的委派调用会先返回，不能据此判完成。 */
    private fun toolResultSettled(thread: ThreadLanes, event: JSONObject): Boolean {
        val callId = jsonStr(event, "callId") ?: return false
        val lane = thread.lanes[callId] ?: return false
        // 有独立父会话标识的子线程以自身生命周期为准，派发工具返回只代表已提交。
        if (lane.status != SubagentStatus.RUNNING || lane.background ||
            (lane.parentAgentId != null && !event.optBoolean("isError", false))) return false
        lane.status = if (event.optBoolean("isError", false)) SubagentStatus.FAILED else SubagentStatus.COMPLETED
        lane.endedAtMs = timeOf(event)
        if (lane.agentId == "agy:$callId") lane.summary = (jsonStr(event, "errorText") ?: jsonStr(event, "text"))?.take(4000)
        lane.endedByToolResult = true
        return true
    }

    private fun registerPendingApproval(thread: ThreadLanes, event: JSONObject): Boolean {
        val request = event.optJSONObject("request") ?: return false
        val requestId = jsonStr(request, "requestId") ?: return false
        val callId = jsonStr(request, "callId")
        val agentId = resolveRequestAgentId(thread, request, callId) ?: return false
        val lane = laneForAgentOrCreate(thread, agentId)
        resumeLane(lane, event)
        val toolName = jsonStr(request, "toolName") ?: "tool"
        val argsJson = request.optJSONObject("input")?.toString() ?: "{}"
        val view = runCatching { DshToolPresenter.describe(toolName, argsJson) }.getOrNull()
        val reason = jsonStr(request, "description")
            ?: jsonStr(request, "reason")
            ?: listOfNotNull(view?.verb?.takeIf { it.isNotBlank() }, view?.summary?.takeIf { it.isNotBlank() }).joinToString(" ")
        val gate = SafetyGateState(
            id = requestId,
            toolCallId = callId.orEmpty(),
            toolName = toolName,
            targetPath = view?.targetPath.orEmpty(),
            reason = reason,
            diff = view?.diff,
            status = GateStatus.PENDING,
        )
        thread.pendingApprovals[requestId] = PendingApproval(agentId, lane.laneId, gate, timeOf(event))
        return true
    }

    private fun registerPendingQuestion(thread: ThreadLanes, event: JSONObject): Boolean {
        val request = event.optJSONObject("request") ?: return false
        val requestId = jsonStr(request, "requestId") ?: return false
        val callId = jsonStr(request, "callId")
        val agentId = resolveRequestAgentId(thread, request, callId) ?: return false
        val lane = laneForAgentOrCreate(thread, agentId)
        val questions = request.optJSONArray("questions") ?: JSONArray()
        val question = (0 until questions.length()).mapNotNull { questions.optJSONObject(it) }.firstOrNull() ?: return false
        resumeLane(lane, event)
        val rawOptions = question.optJSONArray("options") ?: JSONArray()
        val options = (0 until rawOptions.length()).mapNotNull { index ->
            val option = rawOptions.optJSONObject(index) ?: return@mapNotNull null
            val label = jsonStr(option, "label") ?: return@mapNotNull null
            QuestionOptionState(label, jsonStr(option, "description"))
        }
        val gate = QuestionGateState(
            eventId = requestId,
            sessionId = "",
            question = jsonStr(question, "question").orEmpty(),
            detail = jsonStr(question, "detail"),
            options = options,
            status = GateStatus.PENDING,
        )
        thread.pendingQuestions[requestId] = PendingQuestion(agentId, lane.laneId, gate, timeOf(event))
        return true
    }

    /** 子代理的审批/提问通常带 request.agentId；旧后端没带时用 lane 内工具调用 callId 反查归属。 */
    private fun resolveRequestAgentId(thread: ThreadLanes, request: JSONObject, callId: String?): String? {
        jsonStr(request, "agentId")?.let { return it }
        val laneId = callId?.let { thread.toolCallLane[it] } ?: return null
        return thread.lanes[laneId]?.agentId
    }

    // ── lane 查找 ─────────────────────────────────────────────────────────────

    private fun laneForLaneId(thread: ThreadLanes, laneId: String, event: JSONObject? = null): Lane {
        thread.lanes[laneId]?.let { return it }
        val lane = Lane(laneId, laneId)
        event?.let { lane.startedAtMs = timeOf(it) }
        thread.lanes[laneId] = lane
        thread.laneByAgent.putIfAbsent(laneId, laneId)
        return lane
    }

    private fun laneForAgent(thread: ThreadLanes, agentId: String): Lane? {
        val laneId = thread.laneByAgent[agentId] ?: return thread.lanes[agentId]
        return thread.lanes[laneId]
    }

    private fun laneForAgentOrCreate(thread: ThreadLanes, agentId: String): Lane =
        laneForAgent(thread, agentId) ?: laneForLaneId(thread, agentId)

    private fun mergeRetained(current: Lane, old: Lane) {
        if (!current.lifecycleSeen && old.lifecycleSeen) {
            current.status = old.status
            current.endedAtMs = old.endedAtMs
            current.endedByToolResult = old.endedByToolResult
            current.lifecycleSeen = true
        }
        if (current.description.isBlank() && old.description.isNotBlank()) current.description = old.description
        if (current.kind == null) current.kind = old.kind
        if (current.model == null) current.model = old.model
        if (current.parentAgentId == null) current.parentAgentId = old.parentAgentId
        if (current.depth == 1 && old.depth > 1) current.depth = old.depth
        if (current.startedAtMs == 0L) current.startedAtMs = old.startedAtMs
        if (current.summary.isNullOrBlank() && !old.summary.isNullOrBlank()) current.summary = old.summary
        if (current.lastTool == null) current.lastTool = old.lastTool
        if (current.tokens == null) current.tokens = old.tokens
        if (current.toolUses == null) current.toolUses = old.toolUses
        if (current.durationMs == null) current.durationMs = old.durationMs
        if (!current.background) current.background = old.background
    }

    // ── 选择、停止与历史分页（供 AgentChatController 的挂起操作回填） ──────────────

    fun select(threadId: String, agentId: String?) {
        synchronized(lock) {
            val thread = threads[threadId] ?: return
            thread.selectedAgentId = agentId?.takeIf { id -> laneForAgent(thread, id) != null }
            thread.notice = null
            publishLocked(threadId)
        }
    }

    fun setNotice(threadId: String, text: String?) {
        synchronized(lock) {
            val thread = threads.getOrPut(threadId) { ThreadLanes() }
            thread.notice = text
            publishLocked(threadId)
        }
    }

    fun clearNotice(threadId: String) {
        setNotice(threadId, null)
    }

    fun item(threadId: String, agentId: String): SubagentItem? =
        _states.value[threadId]?.items?.firstOrNull { it.agentId == agentId }

    fun runningAgentIds(threadId: String): List<String> = synchronized(lock) {
        threads[threadId]?.lanes?.values
            ?.filter { it.status == SubagentStatus.RUNNING && !it.agentId.startsWith("agy:") }
            ?.map { it.agentId }
            ?.distinct()
            ?: emptyList()
    }

    /** 标记某个子代理正在停止；重复调用或在非运行状态下返回 false。 */
    fun beginStop(threadId: String, agentId: String): Boolean {
        if (agentId.startsWith("agy:")) return false
        var started = false
        synchronized(lock) {
            val thread = threads[threadId]
            val lane = thread?.let { laneForAgent(it, agentId) }
            if (thread != null && lane != null && lane.status == SubagentStatus.RUNNING && thread.stopping.add(agentId)) {
                started = true
                publishLocked(threadId)
            }
        }
        return started
    }

    fun finishStop(threadId: String, agentId: String, stopped: Boolean?, error: String? = null) {
        synchronized(lock) {
            val thread = threads[threadId] ?: return
            thread.stopping.remove(agentId)
            when {
                error != null -> thread.notice = "停止子代理失败：$error"
                stopped == false -> thread.notice = "后端不认得这个子代理，可能已结束"
            }
            publishLocked(threadId)
        }
    }

    /** 该子代理的实时记录为空且还没加载过历史时，返回 true（选中时自动读最新一页）。 */
    fun needsInitialHistory(threadId: String, agentId: String): Boolean = synchronized(lock) {
        val thread = threads[threadId]
        val lane = thread?.let { laneForAgent(it, agentId) }
        when {
            thread == null || lane == null -> false
            lane.transcript.messages().isNotEmpty() -> false
            else -> {
                val saved = thread.saved[agentId]
                saved == null || (!saved.loaded && !saved.loading)
            }
        }
    }

    /** 发起一次 subagent-history 读取前的状态登记；返回空表示当前不能/无需读取。 */
    fun beginHistory(threadId: String, agentId: String, older: Boolean): HistoryRequest? = synchronized(lock) {
        val thread = threads[threadId]
        val lane = thread?.let { laneForAgent(it, agentId) }
        if (thread == null || lane == null) {
            null
        } else {
            val saved = thread.saved.getOrPut(agentId) { SavedHistory() }
            if (saved.loading || (older && (!saved.loaded || !saved.hasOlder))) {
                null
            } else {
                val window = if (older) {
                    AgentSubagentWindow(SUBAGENT_HISTORY_PAGE, saved.skippedFromStart, saved.sourceCursor)
                } else {
                    null
                }
                saved.loading = true
                saved.error = null
                saved.generation += 1
                publishLocked(threadId)
                HistoryRequest(agentId, window, saved.generation)
            }
        }
    }

    /** 合并一页 subagent-history 结果；generation 不匹配（期间重置/清理）的结果直接丢弃。 */
    fun applyHistory(threadId: String, agentId: String, request: HistoryRequest, page: AgentSubagentHistoryPage) {
        synchronized(lock) {
            val thread = threads[threadId] ?: return
            val saved = thread.saved[agentId] ?: return
            if (saved.generation != request.generation) return
            saved.loading = false
            saved.error = null
            // agy 的序号按记录位置生成。刷新尾页时只替换重叠区，保留已经翻出的旧页。
            val first = page.events.firstOrNull()?.optLong("seq", -1) ?: -1L
            val keepPrefix = agentId.startsWith("agy:") && request.window == null &&
                page.skippedFromStart > saved.skippedFromStart && first > 0 &&
                saved.events.any { it.optLong("seq") == first }
            if (request.window == null) {
                if (keepPrefix) saved.events.removeAll { it.optLong("seq") >= first }
                else saved.events.clear()
                saved.events.addAll(page.events)
            } else if (page.events.isNotEmpty()) {
                saved.events.addAll(0, page.events)
            }
            saved.loaded = true
            val progressed = page.sourceCursor != null || page.skippedFromStart > 0
            if (!keepPrefix) {
                saved.hasOlder = page.hasOlder && progressed
                saved.skippedFromStart = page.skippedFromStart.coerceAtLeast(0)
            }
            saved.sourceCursor = page.sourceCursor ?: if (saved.hasOlder) saved.sourceCursor else null
            val transcript = AgentTranscript(lane = true)
            transcript.reset(saved.events.toList())
            saved.messages = transcript.messages()
            publishLocked(threadId)
        }
    }

    fun failHistory(threadId: String, agentId: String, request: HistoryRequest?, message: String) {
        synchronized(lock) {
            val thread = threads[threadId] ?: return
            val saved = thread.saved[agentId] ?: return
            if (request != null && saved.generation != request.generation) return
            saved.loading = false
            saved.error = message.ifBlank { "加载子代理记录失败" }
            publishLocked(threadId)
        }
    }

    // ── 状态快照 ──────────────────────────────────────────────────────────────

    private fun publishLocked(threadId: String) {
        val thread = threads[threadId]
        val snapshot = if (thread == null) ThreadSubagentState() else snapshotOf(thread)
        _states.update { current ->
            if (thread == null) current - threadId else current + (threadId to snapshot)
        }
    }

    private fun snapshotOf(thread: ThreadLanes): ThreadSubagentState {
        val items = thread.lanes.values.map { itemOf(thread, it) }
            .sortedWith(compareBy<SubagentItem> { it.startedAtMs.takeIf { t -> t > 0L } ?: Long.MAX_VALUE }.thenBy { it.laneId })
        val selectedId = thread.selectedAgentId?.takeIf { id -> items.any { it.agentId == id } }
        return ThreadSubagentState(
            items = items,
            selectedAgentId = selectedId,
            detail = selectedId?.let { detailOf(thread, it) },
            stopping = thread.stopping.toSet(),
            notice = thread.notice,
        )
    }

    private fun itemOf(thread: ThreadLanes, lane: Lane): SubagentItem {
        val approvals = thread.pendingApprovals.values.filter { it.agentId == lane.agentId }.map { it.gate }
        val questions = thread.pendingQuestions.values.filter { it.agentId == lane.agentId }.map { it.gate }
        return SubagentItem(
            agentId = lane.agentId,
            laneId = lane.laneId,
            parentAgentId = lane.parentAgentId,
            depth = lane.depth,
            description = lane.description,
            kind = lane.kind,
            model = lane.model,
            background = lane.background,
            status = lane.status,
            summary = lane.summary,
            lastTool = lane.lastTool,
            tokens = lane.tokens ?: tokenFallback(lane, thread.saved[lane.agentId]),
            toolUses = lane.toolUses,
            durationMs = lane.durationMs,
            startedAtMs = lane.startedAtMs,
            endedAtMs = lane.endedAtMs,
            pendingApprovals = approvals,
            pendingQuestions = questions,
        )
    }

    /** Token 只取真实数据：优先协议 usage.total，没有时累加该子代理消息上的真实输入/输出 Token。 */
    private fun tokenFallback(lane: Lane, saved: SavedHistory?): Long? {
        fun sum(messages: List<ChatMessage>): Long =
            messages.filter { it.role == MessageRole.ASSISTANT }.sumOf { (it.inputTokens ?: 0L) + (it.outputTokens ?: 0L) }
        val live = runCatching { sum(lane.transcript.messages()) }.getOrDefault(0L)
        if (live > 0L) return live
        val history = saved?.messages?.let { runCatching { sum(it) }.getOrDefault(0L) } ?: 0L
        return history.takeIf { it > 0L }
    }

    private fun detailOf(thread: ThreadLanes, agentId: String): SubagentDetail {
        val lane = laneForAgent(thread, agentId)
        val saved = thread.saved[agentId]
        val live = runCatching { lane?.transcript?.messages().orEmpty() }.getOrDefault(emptyList())
        val savedMessages = saved?.messages.orEmpty().mapIndexed { index, message ->
            message.copy(id = "saved:$index:${message.id}")
        }
        return SubagentDetail(
            liveMessages = live,
            savedMessages = savedMessages,
            historyLoaded = saved?.loaded == true,
            historyLoading = saved?.loading == true && !(agentId.startsWith("agy:") && saved.loaded),
            historyHasOlder = saved?.loaded == true && saved.hasOlder,
            historyError = saved?.error,
        )
    }

    private companion object {
        fun timeOf(event: JSONObject): Long = jsonLong(event, "time") ?: System.currentTimeMillis()

        fun applyUsage(lane: Lane, usage: JSONObject) {
            val total = jsonLong(usage, "total")
            val input = jsonLong(usage, "input")
            val output = jsonLong(usage, "output")
            when {
                total != null -> lane.tokens = total
                input != null || output != null -> lane.tokens = (input ?: 0L) + (output ?: 0L)
            }
            jsonInt(usage, "toolUses")?.let { lane.toolUses = it }
            jsonLong(usage, "durationMs")?.let { lane.durationMs = it }
        }

        fun subagentStatusOf(raw: String?): SubagentStatus = when (raw?.lowercase()) {
            "completed", "succeeded", "success", "done" -> SubagentStatus.COMPLETED
            "failed", "error" -> SubagentStatus.FAILED
            "cancelled", "canceled", "stopped", "aborted" -> SubagentStatus.CANCELLED
            "running", "in_progress", "pending" -> SubagentStatus.RUNNING
            else -> SubagentStatus.UNKNOWN
        }

        fun jsonStr(json: JSONObject, key: String): String? =
            if (json.has(key) && !json.isNull(key)) json.optString(key).takeIf { it.isNotEmpty() } else null

        fun jsonInt(json: JSONObject, key: String): Int? =
            if (json.has(key) && !json.isNull(key)) json.optInt(key) else null

        fun jsonLong(json: JSONObject, key: String): Long? =
            if (json.has(key) && !json.isNull(key)) json.optLong(key).takeIf { it > 0L } else null
    }
}