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

enum class WorkbenchTab(val label: String) { CODE("文件"), BROWSER("浏览器"), OFFICE("Office"), DOCUMENTS("文档"), TERMINAL("终端与设备"), CHAT("会话"),
    SERIAL("串口"), USB("USB"), BLUETOOTH("蓝牙"), NETWORK("局域网"),
    TASKS("任务中心"), PORTS("端口"), GIT("Git") }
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
    /** 浮动窗口及其位置（dp）；不在其中的可见窗口都停靠在网格里。 */
    val floats: Map<WorkbenchTab, PaneBox> = emptyMap(),
    /** 浮窗层级，末尾在最上。 */
    val order: List<WorkbenchTab> = emptyList(),
    val minimized: Set<WorkbenchTab> = emptySet(),
    /** 窄屏上暂时回到会话，工具窗仍保留。 */
    val toolHidden: Boolean = false,
    /** “终端与设备”合并窗当前页。 */
    val hubPage: WorkbenchTab = WorkbenchTab.TERMINAL,
    /** 窗口已满时等待用户选择去处的窗口。 */
    val overflow: WorkbenchTab? = null,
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
    /** 只显示命令，不混入会话搜索。 */
    val commandsOnly: Boolean = false,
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
    private val _state = MutableStateFlow(
        if (Preference.RestoreLayout.enabled) ShellUiState(splitRatio = prefs.splitRatio, rowRatio = prefs.rowSplitRatio) else ShellUiState())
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
            // 屏幕适配只改变显示方式，窗口本身全部保留，变宽后原样还原。
            it.copy(layoutRatio = mode.ratio, sidebarOpen = false, toolHidden = mode.ratio == DeskRatio.PHONE && !it.isShown(it.activeTab))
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
    fun setCommands(open: Boolean, only: Boolean = false) = _state.update { it.copy(commandsOpen = open, commandsOnly = only) }
    fun toggleTerminalPanel() = togglePanel(WorkbenchTab.TERMINAL)

    fun revealChat() {
        _state.update {
            val next = it.copy(sidebarOpen = false)
            if (it.isPhone) next.copy(toolHidden = true) else next.restore(WorkbenchTab.CHAT)
        }
        persistLayout()
    }

    fun setSidebar(open: Boolean) = _state.update { it.copy(sidebarOpen = open) }
    fun toggleSidebar() = _state.update { it.copy(sidebarOpen = !it.sidebarOpen) }
    fun setWorkbench(open: Boolean) {
        if (open) selectTab(state.value.activeTab)
        else {
            if (state.value.isPhone) edit(persist = false) { it.copy(toolHidden = true) }
            else edit { it.withPanes(listOf(WorkbenchTab.CHAT)) }
        }
    }
    fun toggleWorkbench() = setWorkbench(!state.value.workbenchOpen)
    fun selectTab(tab: WorkbenchTab) {
        if (tab in devicePages) openDevices(tab) else edit { it.openPane(tab) }
    }

    /** 工作台可用区域（dp），由界面回报，仅用于计算新浮窗的默认位置。 */
    internal var area: Pair<Float, Float> = 960f to 640f

    /** 所有窗口操作的统一提交入口。 */
    internal fun edit(persist: Boolean = true, transform: (ShellUiState) -> ShellUiState) {
        val before = _state.value
        _state.update(transform)
        if (persist && _state.value !== before) persistLayout()
    }
    internal fun collapsePanes(targets: Set<WorkbenchTab>, axis: PaneDividerAxis) {
        _state.update { it.collapseSide(targets, axis) }
        persistLayout()
    }

    fun closePane(tab: WorkbenchTab) {
        edit { it.withPanes(it.panes - tab).copy(toolHidden = it.isPhone) }
    }
    /** 平板窗口最大化/还原切换；单窗时无需最大化。 */
    fun toggleMaximized(tab: WorkbenchTab) {
        _state.update {
            val next = if (it.maximizedPane == tab) null else tab.takeIf { pane -> pane in it.panes && it.panes.size > 1 }
            it.copy(maximizedPane = next)
        }
    }
    fun togglePanel(tab: WorkbenchTab) {
        val now = state.value
        val showing = if (now.isPhone) now.toolVisible && now.activeTab == tab else now.isShown(tab)
        if (showing) closePane(tab) else selectTab(tab)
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
        if (Preference.RestoreLayout.enabled) prefs.splitRatio = next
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
        if (Preference.RestoreLayout.enabled) prefs.rowSplitRatio = next
        if (_state.value.rowRatio != next) _state.update { it.copy(rowRatio = next) }
        persistLayout()
    }

    /** 切到某个工作区：开启记忆且有本代记录时恢复，否则用默认布局，不沿用上一个项目。 */
    private fun applyWorkspace(id: String) {
        if (workspaceId == id) return
        workspaceId = id
        val saved = if (Preference.RestoreLayout.enabled) workbench.stateOf(id).layout?.takeIf { it.epoch == prefs.layoutEpoch } else null
        _state.update { if (saved != null) it.applyWorkspaceLayout(saved) else it.defaultLayout() }
    }

    /** 布局记忆开关：关闭后保留旧记录但停用；重新开启时以当前布局为起点。 */
    fun rememberLayouts(on: Boolean) {
        if (on == Preference.RestoreLayout.enabled) return
        if (on) prefs.layoutEpoch += 1
        Preference.RestoreLayout.value = if (on) 1 else 0
        persistLayout()
    }

    /** 当前项目在关闭记忆前留下的旧布局。 */
    fun oldLayout(): WorkspaceLayoutMemory? = workspaceId?.let(workbench::stateOf)?.let { saved ->
        saved.layout?.takeIf { it.epoch != prefs.layoutEpoch } ?: saved.oldLayout
    }

    fun restoreOldLayout() { oldLayout()?.let { old -> edit { it.applyWorkspaceLayout(old) } } }

    /** 重置当前项目布局并立即反映到界面；编辑页签、草稿和文档不受影响。 */
    fun resetLayout() {
        workspaceId?.let(workbench::forgetLayout)
        edit(persist = false) { it.defaultLayout() }
    }

    /** 只把布局字段写回当前工作区记忆；设置弹窗、Toast 等外壳字段不参与持久化。 */
    private fun persistLayout() {
        if (!Preference.RestoreLayout.enabled) return
        val id = workspaceId ?: return
        workbench.rememberLayout(id, _state.value.toWorkspaceLayoutMemory().copy(epoch = prefs.layoutEpoch))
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
