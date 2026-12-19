package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.SafetyGateState
import java.util.Locale

/*
 * 子代理管理的只读视图模型与纯逻辑：所有字段都来自既有协议里真实上报的事件，
 * 不估算 Token、不伪造状态；排序、树形层级与格式化都做成纯函数便于单测。
 */

/** 子代理状态（来自 subagent.start / subagent.end 与父工具调用结果）。 */
enum class SubagentStatus(val label: String) {
    RUNNING("运行中"),
    COMPLETED("已完成"),
    FAILED("异常"),
    CANCELLED("已停止"),
    UNKNOWN("待核对"),
}

/** 任务卡片与下拉浮层共用的只读快照。 */
data class SubagentItem(
    val agentId: String,
    val laneId: String,
    val parentAgentId: String? = null,
    val depth: Int = 1,
    val description: String = "",
    val kind: String? = null,
    val model: String? = null,
    val background: Boolean = false,
    val status: SubagentStatus = SubagentStatus.RUNNING,
    val summary: String? = null,
    val lastTool: String? = null,
    val tokens: Long? = null,
    val toolUses: Int? = null,
    val durationMs: Long? = null,
    val startedAtMs: Long = 0L,
    val endedAtMs: Long = 0L,
    val pendingApprovals: List<SafetyGateState> = emptyList(),
    val pendingQuestions: List<QuestionGateState> = emptyList(),
) {
    val running: Boolean get() = status == SubagentStatus.RUNNING
    val hasPendingAuthorization: Boolean get() = pendingApprovals.isNotEmpty() || pendingQuestions.isNotEmpty()

    /** 任务名：优先使用后端上报的任务描述，其次类型，最后退回“子代理”。 */
    val displayName: String
        get() = description.trim().ifBlank { kind?.trim()?.takeIf { it.isNotEmpty() } ?: "子代理" }
}

/** 下拉浮层里的树形行：indent 用于层级缩进。 */
data class SubagentTreeRow(val item: SubagentItem, val indent: Int)

/** 当前选中子代理的对话视图：实时事件折叠结果 + 按页加载的历史。 */
data class SubagentDetail(
    /** 实时事件折叠出的消息（来自主事件流里属于该子代理 lane 的事件）。 */
    val liveMessages: List<ChatMessage> = emptyList(),
    /** 通过 subagent-history 读到的历史消息；id 已加 saved: 前缀避免与实时消息冲突。 */
    val savedMessages: List<ChatMessage> = emptyList(),
    val historyLoaded: Boolean = false,
    val historyLoading: Boolean = false,
    val historyHasOlder: Boolean = false,
    val historyError: String? = null,
) {
    val messages: List<ChatMessage> get() = savedMessages + liveMessages
    val isEmpty: Boolean get() = messages.isEmpty()
}

/** 单个对话线程的子代理 UI 状态快照。 */
data class ThreadSubagentState(
    val items: List<SubagentItem> = emptyList(),
    val selectedAgentId: String? = null,
    val detail: SubagentDetail? = null,
    val stopping: Set<String> = emptySet(),
    val notice: String? = null,
) {
    val hasSubagents: Boolean get() = items.isNotEmpty()
    val runningCount: Int get() = items.count { it.running }
    val pendingAuthorizationCount: Int get() = items.count { it.hasPendingAuthorization }
    val selectedItem: SubagentItem? get() = selectedAgentId?.let { id -> items.firstOrNull { it.agentId == id } }
}

/** 状态点色调语义（UI 负责映射到主题色）。 */
enum class SubagentTone { BUSY, OK, APPROVAL, DANGER, MUTED }

fun subagentTone(item: SubagentItem): SubagentTone = when {
    item.hasPendingAuthorization -> SubagentTone.APPROVAL
    item.status == SubagentStatus.RUNNING -> SubagentTone.BUSY
    item.status == SubagentStatus.COMPLETED -> SubagentTone.OK
    item.status == SubagentStatus.FAILED -> SubagentTone.DANGER
    else -> SubagentTone.MUTED
}

/** 状态文案：有待审批/待回答时优先显示授权状态（授权优先）。 */
fun subagentStatusLabel(item: SubagentItem): String = when {
    item.pendingApprovals.isNotEmpty() -> "待审批"
    item.pendingQuestions.isNotEmpty() -> "待回答"
    else -> item.status.label
}

/** 下拉浮层的树形顺序：父代理在前，子代理缩进跟在各自父级下面；找不到父级或成环的按根节点补在末尾。 */
fun orderSubagentsAsTree(items: List<SubagentItem>): List<SubagentTreeRow> {
    val byAgent = items.associateBy { it.agentId }
    val children = LinkedHashMap<String?, MutableList<SubagentItem>>()
    for (item in items) {
        val parent = item.parentAgentId?.takeIf { it.isNotBlank() && it != item.agentId && byAgent.containsKey(it) }
        children.getOrPut(parent) { ArrayList() }.add(item)
    }
    val out = ArrayList<SubagentTreeRow>()
    val visited = HashSet<String>()
    fun walk(parent: String?, indent: Int) {
        val list = children[parent] ?: return
        for (item in list) {
            if (!visited.add(item.agentId)) continue
            out += SubagentTreeRow(item, indent.coerceAtMost(8))
            if (indent < 8) walk(item.agentId, indent + 1)
        }
    }
    walk(null, 0)
    items.forEach { item -> if (visited.add(item.agentId)) out += SubagentTreeRow(item, 0) }
    return out
}

/** 任务卡片顺序：待授权最前（授权优先），其次运行中，最后其他；同组保持开始时间顺序。 */
fun orderSubagentsForTasks(items: List<SubagentItem>): List<SubagentItem> =
    items.sortedWith(
        compareBy<SubagentItem> {
            when {
                it.hasPendingAuthorization -> 0
                it.running -> 1
                else -> 2
            }
        }.thenBy { it.startedAtMs.takeIf { t -> t > 0L } ?: Long.MAX_VALUE }.thenBy { it.laneId },
    )

/** 运行中按开始时间实时计时；已结束优先用后端上报的 durationMs，否则用起止时间差。 */
fun subagentDurationMs(item: SubagentItem, nowMs: Long): Long = when {
    item.running -> if (item.startedAtMs > 0L) (nowMs - item.startedAtMs).coerceAtLeast(0L) else item.durationMs ?: 0L
    item.durationMs != null -> item.durationMs
    item.endedAtMs > 0L && item.startedAtMs > 0L -> (item.endedAtMs - item.startedAtMs).coerceAtLeast(0L)
    else -> 0L
}

fun formatSubagentDuration(ms: Long): String {
    if (ms <= 0L) return "0 秒"
    val seconds = (ms / 1000L).coerceAtLeast(1L)
    return if (seconds < 60L) "$seconds 秒" else "${seconds / 60L} 分 ${seconds % 60L} 秒"
}

/** Token 只展示真实上报值；未上报时调用方显示“—”，不补零估算。 */
fun formatSubagentTokens(tokens: Long?): String? {
    if (tokens == null || tokens <= 0L) return null
    return if (tokens < 1000L) tokens.toString() else String.format(Locale.US, "%.1fk", tokens / 1000.0)
}

/** 子代理历史每页请求条数（subagent-history 的 window.count）。 */
const val SUBAGENT_HISTORY_PAGE = 100