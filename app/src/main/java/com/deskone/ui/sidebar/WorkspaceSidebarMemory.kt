package com.deskone.ui.sidebar

import android.content.Context
import com.deskone.core.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val SIDEBAR_WORKSPACE_PREFS = "deskone_sidebar"
internal const val KEY_PINNED_WORKSPACES = "pinned_workspaces"
internal const val KEY_RECENT_WORKSPACES = "recent_workspaces"
internal const val RECENT_WORKSPACE_LIMIT = 8
internal const val SIDEBAR_RECENT_WORKSPACE_PREVIEW = 3

/** 工作区 ID 列表的稳定编码：一行一个，过滤空值与重复，不依赖名称。 */
internal fun encodeSidebarIdList(ids: Collection<String>): String =
    ids.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")

internal fun decodeSidebarIdList(raw: String?): List<String> =
    raw.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()

/**
 * 侧栏工作区置顶与最近使用记忆。置顶列表保持置顶顺序，最近列表按最近使用倒序；
 * 只保存稳定工作区 ID，工作区改名不影响。移除/不存在的工作区由 [prune] 清理。
 */
internal class WorkspaceSidebarMemory internal constructor(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    constructor(context: Context) : this(
        read = { key -> context.getSharedPreferences(SIDEBAR_WORKSPACE_PREFS, Context.MODE_PRIVATE).getString(key, null) },
        write = { key, value ->
            context.getSharedPreferences(SIDEBAR_WORKSPACE_PREFS, Context.MODE_PRIVATE).edit().putString(key, value).apply()
        },
    )

    private val _pinnedIds = MutableStateFlow(decodeSidebarIdList(read(KEY_PINNED_WORKSPACES)))
    val pinnedIds: StateFlow<List<String>> = _pinnedIds.asStateFlow()

    private val _recentIds = MutableStateFlow(decodeSidebarIdList(read(KEY_RECENT_WORKSPACES)))
    val recentIds: StateFlow<List<String>> = _recentIds.asStateFlow()

    private val order = MutableStateFlow(decodeSidebarIdList(read("manual_order")))
    val manualOrder = order.asStateFlow()

    fun move(group: List<String>, index: Int, delta: Int, pinned: Boolean) {
        if (index !in group.indices || index + delta !in group.indices) return
        val next = group.toMutableList().apply { add(index + delta, removeAt(index)) }
        val target = if (pinned) _pinnedIds else order
        target.value = next
        write(if (pinned) KEY_PINNED_WORKSPACES else "manual_order", encodeSidebarIdList(next))
    }

    fun setPinned(workspaceId: String, pinned: Boolean) {
        val id = workspaceId.trim()
        if (id.isEmpty()) return
        val current = _pinnedIds.value
        val next = if (pinned) {
            if (id in current) current else listOf(id) + current
        } else {
            current - id
        }
        if (next == current) return
        _pinnedIds.value = next
        write(KEY_PINNED_WORKSPACES, encodeSidebarIdList(next))
    }

    fun togglePinned(workspaceId: String) {
        setPinned(workspaceId, workspaceId.trim() !in _pinnedIds.value)
    }

    /** 选中/打开工作区时把它移到最近列表最前，超过上限裁掉最旧项。 */
    fun rememberRecent(workspaceId: String) {
        val id = workspaceId.trim()
        if (id.isEmpty()) return
        val current = _recentIds.value
        if (current.firstOrNull() == id) return
        val next = (listOf(id) + current.filterNot { it == id }).take(RECENT_WORKSPACE_LIMIT)
        _recentIds.value = next
        write(KEY_RECENT_WORKSPACES, encodeSidebarIdList(next))
    }

    fun forget(workspaceId: String) {
        val id = workspaceId.trim()
        if (id.isEmpty()) return
        val pinned = _pinnedIds.value
        val recent = _recentIds.value
        val manual = order.value
        val nextManual = manual - id
        if (nextManual != manual) {
            order.value = nextManual
            write("manual_order", encodeSidebarIdList(nextManual))
        }
        val nextPinned = pinned - id
        val nextRecent = recent - id
        if (nextPinned != pinned) {
            _pinnedIds.value = nextPinned
            write(KEY_PINNED_WORKSPACES, encodeSidebarIdList(nextPinned))
        }
        if (nextRecent != recent) {
            _recentIds.value = nextRecent
            write(KEY_RECENT_WORKSPACES, encodeSidebarIdList(nextRecent))
        }
    }

    /** 清理已经不存在的工作区，避免旧 ID 继续占位或误排。 */
    fun prune(aliveWorkspaceIds: Collection<String>) {
        val kept = order.value.filter { it in aliveWorkspaceIds }
        if (kept != order.value) {
            order.value = kept
            write("manual_order", encodeSidebarIdList(kept))
        }
        val alive = aliveWorkspaceIds.toSet()
        val pinned = _pinnedIds.value
        val recent = _recentIds.value
        val nextPinned = pinned.filter { it in alive }
        val nextRecent = recent.filter { it in alive }
        if (nextPinned != pinned) {
            _pinnedIds.value = nextPinned
            write(KEY_PINNED_WORKSPACES, encodeSidebarIdList(nextPinned))
        }
        if (nextRecent != recent) {
            _recentIds.value = nextRecent
            write(KEY_RECENT_WORKSPACES, encodeSidebarIdList(nextRecent))
        }
    }
}

/** 侧栏内共享同一份置顶/最近记忆，避免多个页面各自读取导致状态不同步。 */
internal object WorkspaceSidebarMemoryStore {
    @Volatile
    private var instance: WorkspaceSidebarMemory? = null

    fun get(context: Context): WorkspaceSidebarMemory =
        instance ?: synchronized(this) {
            instance ?: WorkspaceSidebarMemory(context.applicationContext ?: context).also { instance = it }
        }
}

/**
 * 工作区展示顺序：置顶工作区按置顶顺序排最前，其次按最近使用倒序，其余保持原有顺序。
 * 失效 ID 自动忽略，不会重复展示同一工作区。
 */
internal fun orderSidebarWorkspaces(
    projects: List<Project>,
    pinnedIds: List<String>,
    recentIds: List<String>,
): List<Project> {
    val byId = projects.associateBy { it.id }
    val pinned = pinnedIds.asSequence().distinct().mapNotNull { byId[it] }.toList()
    val usedIds = pinned.mapTo(HashSet()) { it.id }
    val recent = recentIds.asSequence().distinct().mapNotNull { byId[it] }.filter { usedIds.add(it.id) }.toList()
    val rest = projects.filter { it.id !in usedIds }
    return pinned + recent + rest
}

/** 最近工作区快捷预览：只保留仍存在的最近使用项，按最近顺序截取前 [limit] 个。 */
internal fun recentWorkspaceProjects(
    projects: List<Project>,
    recentIds: List<String>,
    limit: Int = SIDEBAR_RECENT_WORKSPACE_PREVIEW,
): List<Project> {
    if (limit <= 0) return emptyList()
    val byId = projects.associateBy { it.id }
    return recentIds.asSequence().distinct().mapNotNull { byId[it] }.take(limit).toList()
}