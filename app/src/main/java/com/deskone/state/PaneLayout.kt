package com.deskone.state

import com.deskone.core.model.DeskRatio

internal fun ShellUiState.withPanes(next: List<WorkbenchTab>, focus: WorkbenchTab = activeTab): ShellUiState {
    if (WorkbenchTab.CHAT !in next) return this
    val tools = next - WorkbenchTab.CHAT
    return copy(panes = next, sidebarOpen = false, workbenchOpen = tools.isNotEmpty(),
        activeTab = focus.takeIf { it in tools } ?: tools.lastOrNull() ?: WorkbenchTab.CODE,
        terminalOpen = WorkbenchTab.TERMINAL in tools)
}

internal fun ShellUiState.openPane(tab: WorkbenchTab): ShellUiState {
    val next = when {
        tab in panes -> panes
        layoutRatio == DeskRatio.PHONE -> listOf(WorkbenchTab.CHAT, tab)
        panes.size < 4 -> panes + tab
        else -> panes.map { if (it == activeTab) tab else it }
    }
    return withPanes(next, tab)
}

internal fun ShellUiState.moveTo(tab: WorkbenchTab, target: Int): ShellUiState {
    val index = panes.indexOf(tab)
    if (index < 0 || target !in panes.indices || index == target) return this
    val next = panes.toMutableList()
    next[index] = next[target]
    next[target] = tab
    return withPanes(next)
}

internal data class PaneDrop(val index: Int, val stacked: Boolean = false, val splitLeft: Boolean = false)

/** 双窗可拖到上下边缘改为纵向，三窗可将分割区移至任一侧。 */
internal fun paneDrop(count: Int, x: Float, y: Float, dividerX: Float, dividerY: Float, leftSplit: Boolean): PaneDrop {
    val right = x >= dividerX
    val below = y >= dividerY
    return when (count) {
        2 -> if (y < .22f || y > .78f) PaneDrop(if (y < .5f) 0 else 1, stacked = true)
            else PaneDrop(if (right) 1 else 0)
        3 -> {
            val splitLeft = if (y < .23f || y > .77f) !right else leftSplit
            val index = if (right == splitLeft) 0 else if (below) 2 else 1
            PaneDrop(index, splitLeft = splitLeft)
        }
        4 -> PaneDrop((if (right) 1 else 0) + (if (below) 2 else 0))
        else -> PaneDrop(0)
    }
}
