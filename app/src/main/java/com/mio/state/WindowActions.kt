package com.mio.state

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 设备相关入口：优先显示正在使用的那一页；已拆成独立窗口时直接聚焦。 */
internal fun ShellController.openDevices(page: WorkbenchTab = WorkbenchTab.TERMINAL) =
    edit { if (page in it.panes || page !in devicePages) it.copy(hubPage = page).openPane(page)
        else it.copy(hubPage = page).openPane(WorkbenchTab.TERMINAL) }

/** 把合并页拆成独立窗口；已满时弹出选择。 */
internal fun ShellController.detach(page: WorkbenchTab, box: PaneBox? = null) = edit { state ->
    val next = state.copy(hubPage = WorkbenchTab.TERMINAL).openPane(page)
    if (page !in next.panes) next.copy(hubPage = state.hubPage) else if (box == null) next else next.floatAt(page, box)
}

internal fun ShellController.mergePane(page: WorkbenchTab) = edit { it.merge(page) }
internal fun ShellController.focusPane(tab: WorkbenchTab) {
    val now = state.value
    if (now.activeTab != tab && tab != WorkbenchTab.CHAT || tab in now.floats && now.order.lastOrNull() != tab)
        edit(persist = tab in now.floats) { it.restore(tab) }
}
internal fun ShellController.minimizePane(tab: WorkbenchTab) = edit { it.minimize(tab) }
internal fun ShellController.restorePane(tab: WorkbenchTab) = edit { it.restore(tab) }
internal fun ShellController.dockPane(tab: WorkbenchTab) = edit { it.dock(tab) }
internal fun ShellController.dockPane(tab: WorkbenchTab, plan: DockPlan) = edit { it.dockAs(tab, plan) }
internal fun ShellController.swapPane(tab: WorkbenchTab, other: WorkbenchTab) = edit { it.swap(tab, other) }
internal fun ShellController.floatPane(tab: WorkbenchTab, box: PaneBox? = null) = edit {
    it.floatAt(tab, box ?: defaultFloat(tab, it.floats.size, area.first, area.second))
}

internal fun ShellController.replaceWith(old: WorkbenchTab) = edit { state -> state.overflow?.let { state.replace(old, it) } ?: state }
internal fun ShellController.mergeOverflow() = edit { state -> state.overflow?.let(state::merge) ?: state }
internal fun ShellController.cancelOverflow() = edit(persist = false) { it.copy(overflow = null) }

/** 自动请求打开窗口：已满时等用户选择，不代选；返回是否真的打开。 */
internal suspend fun ShellController.requestPane(tab: WorkbenchTab, timeoutMs: Long): Boolean {
    selectTab(tab)
    if (state.value.overflow == tab) {
        withTimeoutOrNull(timeoutMs) { state.first { it.overflow != tab } } ?: cancelOverflow()
    }
    return tab in state.value.panes
}

