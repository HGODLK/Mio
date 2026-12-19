package com.deskone.state

import android.content.Context
import com.deskone.core.storage.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 单个工作区在侧栏里的展示状态；按稳定工作区 ID 保存，工作区改名不影响。 */
data class WorkspacePresentationState(
    val collapsed: Boolean = false,
    val showAllThreads: Boolean = false,
)

/** 持久化键前缀与字段后缀：`workspace.<id>.collapsed`、`workspace.<id>.showAllThreads`。 */
internal const val WORKSPACE_PRESENTATION_PREFIX = "workspace."
internal const val WORKSPACE_COLLAPSED_SUFFIX = ".collapsed"
internal const val WORKSPACE_SHOW_ALL_SUFFIX = ".showAllThreads"

internal fun workspaceCollapsedKey(workspaceId: String): String =
    "$WORKSPACE_PRESENTATION_PREFIX$workspaceId$WORKSPACE_COLLAPSED_SUFFIX"

internal fun workspaceShowAllThreadsKey(workspaceId: String): String =
    "$WORKSPACE_PRESENTATION_PREFIX$workspaceId$WORKSPACE_SHOW_ALL_SUFFIX"

/** 把单个工作区的展示状态编码成稳定键值；两个字段都显式写入，便于持久化层直接保存。 */
internal fun encodeWorkspacePresentation(
    workspaceId: String,
    state: WorkspacePresentationState,
): Map<String, Boolean> = mapOf(
    workspaceCollapsedKey(workspaceId) to state.collapsed,
    workspaceShowAllThreadsKey(workspaceId) to state.showAllThreads,
)

/** 把持久化键值还原为按工作区 ID 索引的展示状态；未知键与非布尔值忽略，缺失字段保持默认值（不强制展开）。 */
internal fun decodeWorkspacePresentation(entries: Map<String, Any?>): Map<String, WorkspacePresentationState> {
    val result = LinkedHashMap<String, WorkspacePresentationState>()
    entries.forEach { (key, raw) ->
        val flag = raw as? Boolean ?: return@forEach
        if (!key.startsWith(WORKSPACE_PRESENTATION_PREFIX)) return@forEach
        val rest = key.removePrefix(WORKSPACE_PRESENTATION_PREFIX)
        when {
            rest.endsWith(WORKSPACE_COLLAPSED_SUFFIX) -> {
                val id = rest.removeSuffix(WORKSPACE_COLLAPSED_SUFFIX)
                if (id.isNotEmpty()) result[id] = (result[id] ?: WorkspacePresentationState()).copy(collapsed = flag)
            }
            rest.endsWith(WORKSPACE_SHOW_ALL_SUFFIX) -> {
                val id = rest.removeSuffix(WORKSPACE_SHOW_ALL_SUFFIX)
                if (id.isNotEmpty()) result[id] = (result[id] ?: WorkspacePresentationState()).copy(showAllThreads = flag)
            }
        }
    }
    return result
}

/**
 * 工作区展示状态控制器：内存里维护按工作区 ID 索引的快照，变更时写回 AppPreferences 的稳定键。
 * 初始化只还原已保存的状态，不会把任何工作区强制展开。
 */
class WorkspacePresentationController internal constructor(
    private val readAll: () -> Map<String, Any?>,
    private val writeBoolean: (String, Boolean) -> Unit,
    private val removeKeys: (Collection<String>) -> Unit,
) {
    constructor(prefs: AppPreferences) : this(
        readAll = { prefs.workspacePresentationEntries() },
        writeBoolean = { key, value -> prefs.putWorkspaceBoolean(key, value) },
        removeKeys = { keys -> prefs.removeWorkspaceKeys(keys) },
    )

    private val _states = MutableStateFlow(decodeWorkspacePresentation(readAll()))
    val states: StateFlow<Map<String, WorkspacePresentationState>> = _states.asStateFlow()

    fun stateOf(workspaceId: String): WorkspacePresentationState = _states.value[workspaceId] ?: WorkspacePresentationState()

    private fun update(workspaceId: String, transform: (WorkspacePresentationState) -> WorkspacePresentationState) {
        if (workspaceId.isBlank()) return
        val current = stateOf(workspaceId)
        val next = transform(current)
        // 没有真实变化时不落盘；首次发生变化的操作会一次写入两个字段。
        if (next == current) return
        encodeWorkspacePresentation(workspaceId, next).forEach { (key, value) -> writeBoolean(key, value) }
        _states.value = _states.value + (workspaceId to next)
    }

    /** 用户点击工作区标题或箭头：在收起/展开之间切换并持久化。 */
    fun setCollapsed(workspaceId: String, collapsed: Boolean) =
        update(workspaceId) { it.copy(collapsed = collapsed) }

    fun toggleCollapsed(workspaceId: String) =
        update(workspaceId) { it.copy(collapsed = !it.collapsed) }

    /** “展开显示全部对话 / 收起”的持久化记忆。 */
    fun setShowAllThreads(workspaceId: String, showAll: Boolean) =
        update(workspaceId) { it.copy(showAllThreads = showAll) }

    fun toggleShowAllThreads(workspaceId: String) =
        update(workspaceId) { it.copy(showAllThreads = !it.showAllThreads) }

    /** 工作区被正式移除后清理对应的持久化展示状态与内存快照。 */
    fun forget(workspaceId: String) {
        if (workspaceId.isBlank()) return
        removeKeys(listOf(workspaceCollapsedKey(workspaceId), workspaceShowAllThreadsKey(workspaceId)))
        if (_states.value.containsKey(workspaceId)) _states.value = _states.value - workspaceId
    }

    /** 清理已不存在的工作区遗留的展示状态键，避免删除后残留或被旧 ID 误用。 */
    fun pruneMissing(workspaceIds: Collection<String>) {
        val alive = workspaceIds.toSet()
        _states.value.keys.filter { it !in alive }.forEach(::forget)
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
    fun forget(context: Context, workspaceId: String) = get(context).forget(workspaceId)
}