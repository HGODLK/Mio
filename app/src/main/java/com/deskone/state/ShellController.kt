package com.deskone.state

import com.deskone.core.model.AppToast
import com.deskone.core.model.DeskLayoutMode
import com.deskone.core.model.DeskRatio
import com.deskone.core.storage.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WorkbenchTab(val label: String) { CODE("文件"), BROWSER("浏览器"), OFFICE("文档"), TERMINAL("终端"), CHAT("会话") }
enum class SettingsSection(val label: String) { GENERAL("通用"), MODELS("模型与 Agent"), ABOUT("关于") }

data class MessageTarget(val threadId: String, val messageId: String)

data class ShellUiState(
    val messageTarget: MessageTarget? = null,
    val layoutRatio: DeskRatio? = null,
    val sidebarOpen: Boolean = false,
    val stacked: Boolean = false,
    val splitLeft: Boolean = false,
    val panes: List<WorkbenchTab> = listOf(WorkbenchTab.CHAT),
    val workbenchOpen: Boolean = false,
    val activeTab: WorkbenchTab = WorkbenchTab.CODE,
    val terminalOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val settingsSection: SettingsSection = SettingsSection.GENERAL,
    val splitRatio: Float = 0.44f,
    val composerFocus: Long = 0,
    val reviewOpen: Boolean = false,
    val tasksOpen: Boolean = false,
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
) {
    private val _state = MutableStateFlow(ShellUiState(splitRatio = prefs.splitRatio))
    val state: StateFlow<ShellUiState> = _state.asStateFlow()
    private var toastCounter = 0L

    fun onLayoutMode(mode: DeskLayoutMode) {
        if (_state.value.layoutRatio == mode.ratio) return
        _state.update {
            val updated = it.copy(layoutRatio = mode.ratio, sidebarOpen = false)
            if (mode.ratio == DeskRatio.PHONE && it.workbenchOpen)
                updated.withPanes(listOf(WorkbenchTab.CHAT,it.activeTab))
            else updated
        }
    }

    fun locateMessage(threadId: String, messageId: String?) = _state.update {
        it.copy(messageTarget = messageId?.let { id -> MessageTarget(threadId, id) })
    }

    fun clearTarget(target: MessageTarget) = _state.update {
        if (it.messageTarget == target) it.copy(messageTarget = null) else it
    }

    fun focusComposer() = _state.update { it.copy(composerFocus = it.composerFocus + 1) }
    fun setReview(open: Boolean) = _state.update { it.copy(reviewOpen = open) }
    fun setTasks(open: Boolean) = _state.update { it.copy(tasksOpen = open) }
    fun setFiles(open: Boolean) = _state.update { it.copy(filesOpen = open) }
    fun setCommands(open: Boolean) = _state.update { it.copy(commandsOpen = open) }
    fun toggleTerminalPanel() = togglePanel(WorkbenchTab.TERMINAL)

    fun revealChat() = _state.update {
        if (it.layoutRatio == DeskRatio.PHONE) it.withPanes(listOf(WorkbenchTab.CHAT))
        else it.copy(sidebarOpen = false)
    }

    fun setSidebar(open: Boolean) = _state.update { it.copy(sidebarOpen = open) }
    fun toggleSidebar() = _state.update { it.copy(sidebarOpen = !it.sidebarOpen) }
    fun setWorkbench(open: Boolean) {
        if (open) selectTab(state.value.activeTab)
        else _state.update { it.withPanes(listOf(WorkbenchTab.CHAT)) }
    }
    fun toggleWorkbench() = setWorkbench(!state.value.workbenchOpen)
    fun selectTab(tab: WorkbenchTab) {
        val current = state.value
        if (tab !in current.panes && current.panes.size == 4) showToast("最多四个窗口，已替换最近打开的工具窗口")
        _state.update { it.openPane(tab) }
    }
    fun closePane(tab: WorkbenchTab) = _state.update { it.withPanes(it.panes - tab) }
    fun togglePanel(tab: WorkbenchTab) {
        if (tab in state.value.panes) closePane(tab) else selectTab(tab)
    }
    internal fun movePane(tab: WorkbenchTab, drop: PaneDrop) = _state.update {
        it.moveTo(tab, drop.index).copy(stacked = drop.stacked, splitLeft = drop.splitLeft)
    }
    fun setTerminal(open: Boolean) {
        if (open) selectTab(WorkbenchTab.TERMINAL) else closePane(WorkbenchTab.TERMINAL)
    }
    fun toggleTerminal() = toggleTerminalPanel()
    fun setSplitRatio(ratio: Float) {
        val clamped = ratio.coerceIn(0.32f, 0.62f)
        prefs.splitRatio = clamped
        _state.update { it.copy(splitRatio = clamped) }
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
