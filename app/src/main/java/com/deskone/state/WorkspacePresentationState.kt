package com.deskone.state

import android.content.Context
import com.deskone.core.storage.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 每个工作区默认露出的会话数，多出的收进“展开显示”。 */
internal const val THREADS_PER_PROJECT = 5

/** 每点击一次“展开显示”，多露出的会话条数。 */
internal const val THREADS_PER_EXPAND_BATCH = 15

/** 旧版 showAllThreads=true 迁移为 1 批：默认 5 条 + 15 条，避免一次性展开过多。 */
internal const val LEGACY_SHOW_ALL_EXPANDED_BATCHES = 1

/** 单个工作区在侧栏里的展示状态；按稳定工作区 ID 保存，工作区改名不影响。 */
data class WorkspacePresentationState(
    val collapsed: Boolean = false,
    /** 已展开的批次数量：0 表示只显示默认 5 条，每增加 1 批多显示 15 条。 */
    val expandedBatches: Int = 0,
)

/** 持久化键前缀与字段后缀：`workspace.<id>.collapsed`、`workspace.<id>.expandedBatches`。 */
internal const val WORKSPACE_PRESENTATION_PREFIX = "workspace."
internal const val WORKSPACE_COLLAPSED_SUFFIX = ".collapsed"
internal const val WORKSPACE_EXPANDED_BATCHES_SUFFIX = ".expandedBatches"

/** 旧版“展开显示全部”布尔键后缀；只读兼容，不再写入。 */
internal const val WORKSPACE_LEGACY_SHOW_ALL_SUFFIX = ".showAllThreads"

/** 每个工作区的独立工作台记忆（编辑器页签、文档选中与分屏布局）JSON 键后缀。 */
internal const val WORKSPACE_WORKBENCH_SUFFIX = ".workbench"

internal fun workspaceCollapsedKey(workspaceId: String): String =
    "$WORKSPACE_PRESENTATION_PREFIX$workspaceId$WORKSPACE_COLLAPSED_SUFFIX"

internal fun workspaceExpandedBatchesKey(workspaceId: String): String =
    "$WORKSPACE_PRESENTATION_PREFIX$workspaceId$WORKSPACE_EXPANDED_BATCHES_SUFFIX"

internal fun workspaceLegacyShowAllThreadsKey(workspaceId: String): String =
    "$WORKSPACE_PRESENTATION_PREFIX$workspaceId$WORKSPACE_LEGACY_SHOW_ALL_SUFFIX"

internal fun workspaceWorkbenchKey(workspaceId: String): String =
    "$WORKSPACE_PRESENTATION_PREFIX$workspaceId$WORKSPACE_WORKBENCH_SUFFIX"

/** 从展示状态键解析工作区 ID；不是已知展示字段的键返回 null（空 ID 同样忽略）。 */
private fun workspaceIdFromPresentationKey(key: String): String? {
    if (!key.startsWith(WORKSPACE_PRESENTATION_PREFIX)) return null
    val rest = key.removePrefix(WORKSPACE_PRESENTATION_PREFIX)
    val id = when {
        rest.endsWith(WORKSPACE_COLLAPSED_SUFFIX) -> rest.removeSuffix(WORKSPACE_COLLAPSED_SUFFIX)
        rest.endsWith(WORKSPACE_EXPANDED_BATCHES_SUFFIX) -> rest.removeSuffix(WORKSPACE_EXPANDED_BATCHES_SUFFIX)
        rest.endsWith(WORKSPACE_LEGACY_SHOW_ALL_SUFFIX) -> rest.removeSuffix(WORKSPACE_LEGACY_SHOW_ALL_SUFFIX)
        rest.endsWith(WORKSPACE_WORKBENCH_SUFFIX) -> rest.removeSuffix(WORKSPACE_WORKBENCH_SUFFIX)
        else -> return null
    }
    return id.ifEmpty { null }
}

/** 当前已显示的会话数：默认 5 条，每展开 1 批多 15 条，超过总数时收敛到总数。 */
internal fun visibleThreadCount(total: Int, expandedBatches: Int): Int {
    if (total <= 0) return 0
    val base = minOf(total, THREADS_PER_PROJECT)
    val extra = expandedBatches.coerceAtLeast(0).toLong() * THREADS_PER_EXPAND_BATCH
    return (base.toLong() + extra).coerceAtMost(total.toLong()).toInt()
}

/** 还有多少条会话未显示。 */
internal fun remainingThreadCount(total: Int, expandedBatches: Int): Int =
    (total - visibleThreadCount(total, expandedBatches)).coerceAtLeast(0)

/**
 * 工作区底部展开按钮的文案：还有剩余时为“展开显示（N）”（N 为剩余未显示数量），
 * 全部显示完后为“收起”；总数不超过默认 5 条时不需要按钮，返回 null。
 */
internal fun threadExpansionActionLabel(total: Int, expandedBatches: Int): String? {
    if (total <= THREADS_PER_PROJECT) return null
    val remaining = remainingThreadCount(total, expandedBatches)
    return if (remaining > 0) "展开显示（$remaining）" else "收起"
}

/**
 * 把单个工作区的展示状态编码成稳定键值；新状态只写 collapsed 与 expandedBatches，
 * 不再写旧版 showAllThreads 键（旧键仅用于读取迁移）。
 */
internal fun encodeWorkspacePresentation(
    workspaceId: String,
    state: WorkspacePresentationState,
): Map<String, Any> = mapOf(
    workspaceCollapsedKey(workspaceId) to state.collapsed,
    workspaceExpandedBatchesKey(workspaceId) to state.expandedBatches.coerceAtLeast(0),
)

/**
 * 把持久化键值还原为按工作区 ID 索引的展示状态；未知键与失效值忽略，缺失字段保持默认值（不强制展开）。
 * 旧版 `showAllThreads=true` 迁移为 1 批；同一工作区新旧键并存时以新键 `expandedBatches` 为准。
 */
internal fun decodeWorkspacePresentation(entries: Map<String, Any?>): Map<String, WorkspacePresentationState> {
    val collapsed = HashMap<String, Boolean>()
    val batches = HashMap<String, Int>()
    val legacyShowAll = HashMap<String, Boolean>()
    entries.forEach { (key, raw) ->
        val id = workspaceIdFromPresentationKey(key) ?: return@forEach
        when {
            key.endsWith(WORKSPACE_COLLAPSED_SUFFIX) -> {
                val flag = raw as? Boolean ?: return@forEach
                collapsed[id] = flag
            }
            key.endsWith(WORKSPACE_EXPANDED_BATCHES_SUFFIX) -> {
                val count = raw as? Int ?: return@forEach
                if (count >= 0) batches[id] = count
            }
            key.endsWith(WORKSPACE_LEGACY_SHOW_ALL_SUFFIX) -> {
                val flag = raw as? Boolean ?: return@forEach
                legacyShowAll[id] = flag
            }
            // 工作台记忆（编辑器/布局 JSON）由 WorkspaceWorkbenchController 单独解析，不参与侧栏展示状态。
            else -> return@forEach
        }
    }
    val ids = LinkedHashSet<String>().apply {
        addAll(collapsed.keys)
        addAll(batches.keys)
        addAll(legacyShowAll.keys)
    }
    val result = LinkedHashMap<String, WorkspacePresentationState>(ids.size)
    ids.forEach { id ->
        val migratedBatches = if (legacyShowAll[id] == true) LEGACY_SHOW_ALL_EXPANDED_BATCHES else 0
        result[id] = WorkspacePresentationState(
            collapsed = collapsed[id] ?: false,
            expandedBatches = batches[id] ?: migratedBatches,
        )
    }
    return result
}

/**
 * 工作区展示状态控制器：内存里维护按工作区 ID 索引的快照，变更时写回 AppPreferences 的稳定键。
 * 初始化只还原已保存的状态，不会把任何工作区强制展开；旧版 showAllThreads 键只在读取时兼容，
 * 发生变更时写入新 expandedBatches 键并顺手移除旧键。
 */
class WorkspacePresentationController internal constructor(
    private val readAll: () -> Map<String, Any?>,
    private val writeBoolean: (String, Boolean) -> Unit,
    private val writeInt: (String, Int) -> Unit,
    private val removeKeys: (Collection<String>) -> Unit,
) {
    constructor(prefs: AppPreferences) : this(
        readAll = { prefs.workspacePresentationEntries() },
        writeBoolean = { key, value -> prefs.putWorkspaceBoolean(key, value) },
        writeInt = { key, value -> prefs.putWorkspaceInt(key, value) },
        removeKeys = { keys -> prefs.removeWorkspaceKeys(keys) },
    )

    private val _states = MutableStateFlow(decodeWorkspacePresentation(readAll()))
    val states: StateFlow<Map<String, WorkspacePresentationState>> = _states.asStateFlow()

    fun stateOf(workspaceId: String): WorkspacePresentationState = _states.value[workspaceId] ?: WorkspacePresentationState(collapsed = workspaceId == "root-workspace")

    private fun update(workspaceId: String, transform: (WorkspacePresentationState) -> WorkspacePresentationState) {
        if (workspaceId.isBlank()) return
        val current = stateOf(workspaceId)
        val next = transform(current)
        // 没有真实变化时不落盘；首次发生变化的操作会一次写入两个字段。
        if (next == current) return
        encodeWorkspacePresentation(workspaceId, next).forEach { (key, value) ->
            when (value) {
                is Boolean -> writeBoolean(key, value)
                is Int -> writeInt(key, value)
                else -> error("Unsupported workspace presentation value for $key")
            }
        }
        // 新键落盘后移除旧版 showAllThreads，避免新旧两套状态并存。
        removeKeys(listOf(workspaceLegacyShowAllThreadsKey(workspaceId)))
        _states.value = _states.value + (workspaceId to next)
    }

    /** 用户点击工作区标题或箭头：在收起/展开之间切换并持久化。 */
    fun setCollapsed(workspaceId: String, collapsed: Boolean) =
        update(workspaceId) { it.copy(collapsed = collapsed) }

    fun toggleCollapsed(workspaceId: String) =
        update(workspaceId) { it.copy(collapsed = !it.collapsed) }

    /** 点击“展开显示（剩余 N）”：已展开批次 +1（每批多显示 15 条），并持久化。 */
    fun expandMore(workspaceId: String) = update(workspaceId) { current ->
        if (current.expandedBatches == Int.MAX_VALUE) current else current.copy(expandedBatches = current.expandedBatches + 1)
    }

    /** 点击“收起”：展开批次清零，回到只显示默认 5 条，并持久化。 */
    fun collapseExpanded(workspaceId: String) = update(workspaceId) { it.copy(expandedBatches = 0) }

    /** 直接设置已展开批次数量（负数按 0 处理）；供测试与明确的恢复场景使用。 */
    fun setExpandedBatches(workspaceId: String, batches: Int) =
        update(workspaceId) { it.copy(expandedBatches = batches.coerceAtLeast(0)) }

    /** 工作区被正式移除后清理对应的持久化展示状态与内存快照（同时清理旧 showAllThreads 键与新键）。 */
    fun forget(workspaceId: String) {
        if (workspaceId.isBlank()) return
        val keys = linkedSetOf(
            workspaceCollapsedKey(workspaceId),
            workspaceExpandedBatchesKey(workspaceId),
            workspaceLegacyShowAllThreadsKey(workspaceId),
        )
        // 兜底清理同一工作区下的其它展示状态残留键；按解析出的 ID 精确匹配，避免误删 ID 前缀相同的工作区。
        val prefix = "$WORKSPACE_PRESENTATION_PREFIX$workspaceId."
        readAll().keys.filterTo(keys) { it.startsWith(prefix) && workspaceIdFromPresentationKey(it) == workspaceId }
        removeKeys(keys)
        if (_states.value.containsKey(workspaceId)) _states.value = _states.value - workspaceId
    }

    /** 清理已不存在的工作区遗留的展示状态键，避免删除后残留或被旧 ID 误用。 */
    fun pruneMissing(workspaceIds: Collection<String>) {
        val alive = workspaceIds.toSet()
        val stale = linkedSetOf<String>()
        _states.value.keys.filterTo(stale) { it !in alive }
        // 未成功解码的失效/损坏残留键（如类型错误的旧键）也按工作区一并清理。
        readAll().keys.mapNotNull(::workspaceIdFromPresentationKey).filterTo(stale) { it !in alive }
        stale.forEach(::forget)
    }
}

/**
 * 进程内共享的展示状态入口：侧栏（SidebarContent）与工作区删除清理（WorkspaceManagerController.remove）
 * 共用同一个控制器实例，保证写入与清理立即反映到正在显示的侧栏。
 */
object WorkspacePresentation {
    @Volatile
    private var instance: WorkspacePresentationController? = null

    fun get(prefs: AppPreferences): WorkspacePresentationController =
        instance ?: synchronized(this) {
            instance ?: WorkspacePresentationController(prefs).also { instance = it }
        }

    fun get(context: Context): WorkspacePresentationController =
        get(AppPreferences(context.applicationContext ?: context))

    /** 工作区正式删除后的清理钩子，供 WorkspaceManagerController.remove 调用。 */
    fun forget(context: Context, workspaceId: String) {
        get(context).forget(workspaceId)
    }
}