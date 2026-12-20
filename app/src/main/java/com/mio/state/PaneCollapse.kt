package com.mio.state

// 越过实际最小尺寸后留出防误触区。抬手前退回即可取消。
internal fun PaneGridLayout.collapseTargets(
    panes: List<WorkbenchTab>,
    axis: PaneDividerAxis,
    rawRatio: Float,
): Set<WorkbenchTab> {
    val horizontal = axis == PaneDividerAxis.VERTICAL
    val limits = if (horizontal) horizontalLimits else verticalLimits
    if (limits.usable <= 0f || panes.size != boxes.size) return emptySet()
    val start = limits.clamp(PANE_RATIO_MIN * limits.usable)
    val end = limits.clamp(PANE_RATIO_MAX * limits.usable)
    val leading = when {
        rawRatio * limits.usable <= start - 32f -> true
        rawRatio * limits.usable >= end + 32f -> false
        else -> return emptySet()
    }
    return panes.filterIndexed { index, _ ->
        val box = boxes[index]
        if (horizontal) {
            if (leading) box.right <= left + .5f else box.left > left
        } else {
            if (leading) box.bottom <= top + .5f else box.top > top
        }
    }.toSet()
}

internal fun ShellUiState.collapseSide(targets: Set<WorkbenchTab>, axis: PaneDividerAxis): ShellUiState {
    val visible = if (chatCollapsed) panes - WorkbenchTab.CHAT else panes
    val rest = visible - targets
    if (rest.isEmpty() || rest == visible) return this
    val hideChat = WorkbenchTab.CHAT !in rest
    val vertical = axis == PaneDividerAxis.VERTICAL
    return withPanes(if (hideChat) rest + WorkbenchTab.CHAT else rest).copy(
        chatCollapsed = hideChat, maximizedPane = null,
        stacked = vertical && rest.size == 2,
        splitRatio = if (vertical) .5f else splitRatio,
        rowRatio = if (vertical) rowRatio else .5f,
    )
}
