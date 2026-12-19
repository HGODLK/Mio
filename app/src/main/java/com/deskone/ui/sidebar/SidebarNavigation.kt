package com.deskone.ui.sidebar

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deskone.motion.PageMotionPlan
import com.deskone.motion.SettingsTransitions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 侧栏内部导航页面类型；设置仍作为独立弹窗打开。 */
internal enum class SidebarPageKind(val title: String, val depth: Int) {
    HOME("工作区", 0),
    SEARCH("搜索会话", 1),
    WORKSPACES("工作区管理", 1),
    DEVICE_PICKER("打开设备文件夹", 2),
    TASKS("Agent 任务", 1),
    BIND("绑定工作区", 1),
}

/** 侧栏内部页面；[arg] 用于绑定工作区等依赖稳定 ID 的页面。 */
internal data class SidebarPage(
    val kind: SidebarPageKind,
    val arg: String? = null,
) {
    val key: String get() = if (arg.isNullOrBlank()) kind.name else "${kind.name}:$arg"

    companion object {
        val Home = SidebarPage(SidebarPageKind.HOME)
        val Search = SidebarPage(SidebarPageKind.SEARCH)
        val Workspaces = SidebarPage(SidebarPageKind.WORKSPACES)
        val DevicePicker = SidebarPage(SidebarPageKind.DEVICE_PICKER)
        val Tasks = SidebarPage(SidebarPageKind.TASKS)
        fun bind(threadId: String) = SidebarPage(SidebarPageKind.BIND, threadId)
    }
}

/** 压入内部页面：回到主页会清空栈；重复打开同一固定页面时不重复堆叠。 */
internal fun sidebarPush(stack: List<SidebarPage>, page: SidebarPage): List<SidebarPage> {
    if (page.kind == SidebarPageKind.HOME) return listOf(SidebarPage.Home)
    if (stack.lastOrNull() == page) return stack
    if (page.arg == null) {
        val existing = stack.indexOfFirst { it == page }
        if (existing >= 0) return stack.take(existing + 1)
    }
    return stack + page
}

/** 返回上一页；已经在主页时保持主页。 */
internal fun sidebarPop(stack: List<SidebarPage>): List<SidebarPage> =
    if (stack.size <= 1) listOf(SidebarPage.Home) else stack.dropLast(1)

/**
 * 复用设置页二级页左右切换：进入更深页面右向左，返回父页面左向右，位移 28dp、时长 240ms。
 */
internal fun sidebarPageTransition(from: SidebarPage, to: SidebarPage): PageMotionPlan? {
    if (from == to) return null
    val forward = when {
        to.kind.depth > from.kind.depth -> true
        to.kind.depth < from.kind.depth -> false
        else -> to.kind.ordinal > from.kind.ordinal
    }
    return SettingsTransitions.horizontal(forward = forward)
}

/**
 * 侧栏内部页面的滚动位置记忆：按页面稳定 key 各持有一个 [ScrollState]。
 * 页面切换、侧栏关闭重开或页面动画被快速打断时都复用同一实例，
 * 工作区展开批次仍由 WorkspacePresentation 持久化，两者互不影响。
 */
internal class SidebarScrollMemory {
    private val states = mutableMapOf<String, ScrollState>()
    private val lazyStates = mutableMapOf<String, LazyListState>()

    fun stateFor(page: SidebarPage): ScrollState = stateFor(page.key)

    fun stateFor(key: String): ScrollState = states.getOrPut(key) { ScrollState(0) }

    /** 搜索等动画列表页使用的懒加载滚动状态，与普通页滚动记忆并存。 */
    fun lazyStateFor(page: SidebarPage): LazyListState = lazyStates.getOrPut(page.key) { LazyListState() }

    /** 当前各页面保存的滚动位置快照（像素）。 */
    fun snapshot(): Map<String, Int> = states.mapValues { it.value.value }
}

/** 侧栏内部导航状态：单栈 + 搜索/任务筛选等跨页保留的轻量界面状态。 */
@Stable
internal class SidebarUiState {
    var stack by mutableStateOf(listOf(SidebarPage.Home))
        private set

    val page: SidebarPage get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1
    val scrollMemory = SidebarScrollMemory()

    /** 搜索页查询词保留到下次打开搜索，返回主页不清空。 */
    var searchQuery by mutableStateOf("")

    /** Agent 任务页是否只看运行中。 */
    var tasksOnlyRunning by mutableStateOf(true)

    fun open(page: SidebarPage) {
        stack = sidebarPush(stack, page)
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        stack = sidebarPop(stack)
        return true
    }

    fun goHome() {
        stack = listOf(SidebarPage.Home)
    }
}

/**
 * 供外部快捷键/命令面板请求侧栏内部页面，避免继续弹出旧的独立任务/工作区窗口。
 * 侧栏宿主消费请求后会打开侧栏并完成内部导航。
 */
internal object SidebarNavigation {
    private val _pending = MutableStateFlow<SidebarPage?>(null)
    val pending: StateFlow<SidebarPage?> = _pending.asStateFlow()

    fun open(page: SidebarPage) {
        _pending.value = page
    }

    fun openSearch() = open(SidebarPage.Search)

    fun openWorkspaces() = open(SidebarPage.Workspaces)

    fun openTasks() = open(SidebarPage.Tasks)

    fun consume(page: SidebarPage) {
        if (_pending.value == page) _pending.value = null
    }
}