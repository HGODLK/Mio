package com.mio.state

import com.mio.core.model.AppToast
import com.mio.core.model.DeskLayoutMode
import com.mio.core.model.DeskRatio
import com.mio.core.storage.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WorkbenchTab(val label: String) { CODE("文件"), BROWSER("浏览器"), OFFICE("Office"), DOCUMENTS("文档"), TERMINAL("终端"), CHAT("会话") }
enum class SettingsSection(val label: String) {
    GENERAL("设置"),
    INTERACTION("通用"),
    APPEARANCE("外观与阅读"),
    CHAT("对话与个性化"),
    AGENTS("模型与 Agent"),
    MODELS("模型服务"),
    PERSONALIZATION("个性化"),
    EXTENSIONS("工具与扩展"),
    PERMISSIONS("权限管理"),
    WORKSPACES("工作区与工具"),
    RUNTIME("运行与存储"),
    STORAGE("数据与存储"),
    FILES("文件权限"),
    DEVICES("设备"),
    ABOUT("关于"),
}

data class MessageTarget(val threadId: String, val messageId: String)

data class ShellUiState(
    val messageTarget: MessageTarget? = null,
    val layoutRatio: DeskRatio? = null,
    val sidebarOpen: Boolean = false,
    val stacked: Boolean = false,
    val splitLeft: Boolean = false,
    val panes: List<WorkbenchTab> = listOf(WorkbenchTab.CHAT),
    val chatCollapsed: Boolean = false,
    val workbenchOpen: Boolean = false,
    val activeTab: WorkbenchTab = WorkbenchTab.CODE,
    /** 平板上临时最大化的窗口；不写进工作区布局记忆，切换布局/关闭/换位即还原。 */
    val maximizedPane: WorkbenchTab? = null,
    val terminalOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val settingsSection: SettingsSection = SettingsSection.GENERAL,
    /** 左右分栏比例：左侧列占（可用宽度 - 间隙）的归一化比例。 */
    val splitRatio: Float = 0.44f,
    /** 上下分栏比例：上方行占（可用高度 - 间隙）的归一化比例。 */
    val rowRatio: Float = 0.5f,
    val composerFocus: Long = 0,
    val reviewOpen: Boolean = false,
    val filesOpen: Boolean = false,
    val commandsOpen: Boolean = false,
    val toast: AppToast? = null,
    /** 跨页深链：设置弹窗消费后清空，例如运行时失败横幅的“查看日志”。 */
    val detailRequest: String? = null,
)

/** 轻量外壳状态：侧栏、右侧工作台、终端抽屉、分割线与弹窗，不承载业务数据。 */
class ShellController(
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
    private val workbench: WorkspaceWorkbenchController,
) {
    private val _state = MutableStateFlow(ShellUiState(splitRatio = prefs.splitRatio, rowRatio = prefs.rowSplitRatio))
    val state: StateFlow<ShellUiState> = _state.asStateFlow()
    private var toastCounter = 0L
    private var workspaceId: String? = null

    init {
        // 工作区切换由 WorkspaceWorkbench 统一广播；这里只负责把该工作区的分屏布局套回外壳状态。
        scope.launch {
            workbench.selectedWorkspace.collect { id -> if (id != null) applyWorkspace(id) }
        }
    }

    fun onLayoutMode(mode: DeskLayoutMode) {
        if (_state.value.layoutRatio == mode.ratio) return
        _state.update {
            val updated = it.copy(layoutRatio = mode.ratio, chatCollapsed = false, sidebarOpen = false, maximizedPane = null)
            if (mode.ratio == DeskRatio.PHONE && it.workbenchOpen)
                updated.withPanes(listOf(WorkbenchTab.CHAT,it.activeTab))
            else updated
        }
        // 设备比例切换属于适配，不覆盖工作区自己的多窗布局记忆。
    }

    fun locateMessage(threadId: String, messageId: String?) = _state.update {
        it.copy(messageTarget = messageId?.let { id -> MessageTarget(threadId, id) })
    }

    fun clearTarget(target: MessageTarget) = _state.update {
        if (it.messageTarget == target) it.copy(messageTarget = null) else it
    }

    fun focusComposer() = _state.update { it.copy(composerFocus = it.composerFocus + 1) }
    fun setReview(open: Boolean) = _state.update { it.copy(reviewOpen = open) }
    fun setFiles(open: Boolean) = _state.update { it.copy(filesOpen = open) }
    fun setCommands(open: Boolean) = _state.update { it.copy(commandsOpen = open) }
    fun toggleTerminalPanel() = togglePanel(WorkbenchTab.TERMINAL)

    fun revealChat() {
        _state.update {
            if (it.layoutRatio == DeskRatio.PHONE) it.withPanes(listOf(WorkbenchTab.CHAT))
            else it.copy(sidebarOpen = false, chatCollapsed = false, maximizedPane = null)
        }
        persistLayout()
    }

    fun setSidebar(open: Boolean) = _state.update { it.copy(sidebarOpen = open) }
    fun toggleSidebar() = _state.update { it.copy(sidebarOpen = !it.sidebarOpen) }
    fun setWorkbench(open: Boolean) {
        if (open) selectTab(state.value.activeTab)
        else {
            _state.update { it.withPanes(listOf(WorkbenchTab.CHAT)).copy(maximizedPane = null) }
            persistLayout()
        }
    }
    fun toggleWorkbench() = setWorkbench(!state.value.workbenchOpen)
    fun selectTab(tab: WorkbenchTab) {
        val current = state.value
        if (tab !in current.panes && current.panes.size == 4) showToast("最多四个窗口，已替换最近打开的工具窗口")
        _state.update { it.openPane(tab).copy(maximizedPane = null) }
        persistLayout()
    }
    internal fun collapsePanes(targets: Set<WorkbenchTab>, axis: PaneDividerAxis) {
        _state.update { it.collapseSide(targets, axis) }
        persistLayout()
    }

    fun closePane(tab: WorkbenchTab) {
        _state.update { it.withPanes(it.panes - tab).let { next -> next.copy(maximizedPane = next.maximizedPane?.takeIf { it in next.panes && next.panes.size > 1 }) } }
        persistLayout()
    }
    /** 平板窗口最大化/还原切换；单窗时无需最大化。 */
    fun toggleMaximized(tab: WorkbenchTab) {
        _state.update {
            val next = if (it.maximizedPane == tab) null else tab.takeIf { pane -> pane in it.panes && it.panes.size > 1 }
            it.copy(maximizedPane = next)
        }
    }
    fun togglePanel(tab: WorkbenchTab) {
        if (tab in state.value.panes) closePane(tab) else selectTab(tab)
    }
    internal fun movePane(tab: WorkbenchTab, drop: PaneDrop) {
        _state.update { it.moveTo(tab, drop.index).copy(stacked = drop.stacked, splitLeft = drop.splitLeft, maximizedPane = null) }
        persistLayout()
    }
    fun setTerminal(open: Boolean) {
        if (open) selectTab(WorkbenchTab.TERMINAL) else closePane(WorkbenchTab.TERMINAL)
    }
    fun toggleTerminal() = toggleTerminalPanel()
    /** 拖动过程中的实时预览：只更新内存状态，不逐帧写偏好。 */
    fun previewSplitRatio(ratio: Float) {
        val next = normalizePaneRatio(ratio)
        if (_state.value.splitRatio == next) return
        _state.update { it.copy(splitRatio = next) }
    }

    /** 拖动结束或双击复位时保存左右比例。 */
    fun commitSplitRatio(ratio: Float) {
        val next = normalizePaneRatio(ratio)
        prefs.splitRatio = next
        if (_state.value.splitRatio != next) _state.update { it.copy(splitRatio = next) }
        persistLayout()
    }

    /** 兼容旧调用：保存左右比例。 */
    fun setSplitRatio(ratio: Float) = commitSplitRatio(ratio)

    /** 拖动过程中的实时预览：只更新内存状态，不逐帧写偏好。 */
    fun previewRowRatio(ratio: Float) {
        val next = normalizePaneRatio(ratio)
        if (_state.value.rowRatio == next) return
        _state.update { it.copy(rowRatio = next) }
    }

    /** 拖动结束或双击复位时保存上下比例。 */
    fun commitRowRatio(ratio: Float) {
        val next = normalizePaneRatio(ratio)
        prefs.rowSplitRatio = next
        if (_state.value.rowRatio != next) _state.update { it.copy(rowRatio = next) }
        persistLayout()
    }

    /** 切到某个工作区：有布局记忆就恢复，首次进入则沿用当前布局并作为该工作区自己的起点。 */
    private fun applyWorkspace(id: String) {
        if (workspaceId == id) return
        val starting = workspaceId == null
        workspaceId = id
        if (starting && !Preference.RestoreLayout.enabled) return
        val saved = workbench.stateOf(id).layout
        if (saved != null) {
            _state.value = _state.value.applyWorkspaceLayout(saved).copy(maximizedPane = null, chatCollapsed = false)
        } else {
            workbench.rememberLayout(id, _state.value.toWorkspaceLayoutMemory())
        }
    }

    /** 只把布局字段写回当前工作区记忆；设置弹窗、Toast 等外壳字段不参与持久化。 */
    private fun persistLayout() {
        val id = workspaceId ?: return
        workbench.rememberLayout(id, _state.value.toWorkspaceLayoutMemory())
    }

    fun openSettings(section: SettingsSection = SettingsSection.GENERAL) =
        _state.update { it.copy(settingsOpen = true, settingsSection = section) }

    fun openRuntimeLogs() = _state.update { it.copy(settingsOpen = true, settingsSection = SettingsSection.ABOUT, detailRequest = "runtime") }
    fun openProviders() = _state.update { it.copy(settingsOpen = true, settingsSection = SettingsSection.MODELS, detailRequest = "providers") }
    fun consumeDetailRequest() = _state.update { it.copy(detailRequest = null) }

    fun closeSettings() = _state.update { it.copy(settingsOpen = false) }

    fun showToast(text: String) {
        val id = ++toastCounter
        _state.update { it.copy(toast = AppToast(id, text)) }
        scope.launch {
            delay(2800)
            _state.update { if (it.toast?.id == id) it.copy(toast = null) else it }
        }
    }
}
