package com.mio.state

import com.mio.core.model.DeskRatio

/** 会话加最多三个工具窗。停靠、浮动、最小化和被最大化盖住的窗口都计入。 */
internal const val MAX_WINDOWS = 4

/** 默认共用“终端与设备”一窗的工具页，也可各自拆成独立窗口。 */
internal val devicePages = listOf(WorkbenchTab.SERIAL, WorkbenchTab.USB, WorkbenchTab.BLUETOOTH, WorkbenchTab.NETWORK, WorkbenchTab.PORTS)

internal fun ShellUiState.isShown(tab: WorkbenchTab): Boolean =
    tab in panes && tab !in minimized && !(tab == WorkbenchTab.CHAT && chatCollapsed)

/** 参与网格排布的窗口。 */
internal val ShellUiState.docked: List<WorkbenchTab> get() = panes.filter { isShown(it) && it !in floats }

/** 窄屏上工具窗是否盖在会话之上。 */
internal val ShellUiState.toolVisible: Boolean get() = workbenchOpen && !toolHidden

/** 合并页当前实际显示的内容；已拆出去的页不会在两处同时出现。 */
internal val ShellUiState.hubContent: WorkbenchTab
    get() = hubPage.takeIf { it in devicePages && it !in panes } ?: WorkbenchTab.TERMINAL

/** 没有任何可见窗口时把会话放回来，避免留下空白工作台。 */
private fun ShellUiState.keepVisible(): ShellUiState =
    if (panes.any(::isShown)) this else copy(chatCollapsed = false)

private fun ShellUiState.raised(tab: WorkbenchTab) = copy(
    order = if (tab in floats) order - tab + tab else order,
    activeTab = if (tab == WorkbenchTab.CHAT) activeTab else tab,
)

internal fun ShellUiState.withPanes(next: List<WorkbenchTab>, focus: WorkbenchTab = activeTab): ShellUiState {
    if (WorkbenchTab.CHAT !in next || next.size > MAX_WINDOWS) return this
    val tools = next - WorkbenchTab.CHAT
    val hidden = minimized.filterTo(mutableSetOf()) { it in tools }
    return copy(
        panes = next.distinct(), sidebarOpen = false, workbenchOpen = tools.isNotEmpty(),
        activeTab = focus.takeIf { it in tools } ?: tools.lastOrNull { it !in hidden } ?: tools.lastOrNull() ?: WorkbenchTab.CODE,
        terminalOpen = WorkbenchTab.TERMINAL in tools,
        floats = floats.filterKeys { it in next }, minimized = hidden, order = order.filter { it in next },
        maximizedPane = maximizedPane?.takeIf { it in next && next.size > 1 },
        overflow = overflow?.takeIf { it !in next },
    ).keepVisible()
}

/** 打开、聚焦或还原。已满时只登记待选，由用户决定，不顶掉任何窗口。 */
internal fun ShellUiState.openPane(tab: WorkbenchTab): ShellUiState = when {
    tab in panes -> restore(tab)
    panes.size < MAX_WINDOWS -> withPanes(panes + tab, tab).copy(toolHidden = false, maximizedPane = null)
    else -> copy(overflow = tab)
}

internal fun ShellUiState.restore(tab: WorkbenchTab): ShellUiState {
    if (tab !in panes) return this
    val chat = tab == WorkbenchTab.CHAT
    return copy(
        minimized = minimized - tab, chatCollapsed = chatCollapsed && !chat, toolHidden = chat, overflow = null,
        maximizedPane = maximizedPane?.takeIf { it == tab },
    ).raised(tab)
}

internal fun ShellUiState.minimize(tab: WorkbenchTab): ShellUiState {
    if (tab !in panes || panes.none { it != tab && isShown(it) }) return this
    val next = if (tab == WorkbenchTab.CHAT) copy(chatCollapsed = true) else copy(minimized = minimized + tab)
    val shown = next.panes.filter { it != WorkbenchTab.CHAT && next.isShown(it) }
    return next.copy(maximizedPane = maximizedPane?.takeIf { it != tab },
        activeTab = activeTab.takeIf { it in shown } ?: shown.lastOrNull() ?: activeTab)
}

internal fun ShellUiState.floatAt(tab: WorkbenchTab, box: PaneBox): ShellUiState {
    if (tab !in panes) return this
    return copy(floats = floats + (tab to box), minimized = minimized - tab, maximizedPane = null,
        chatCollapsed = chatCollapsed && tab != WorkbenchTab.CHAT).raised(tab)
}

internal fun ShellUiState.dock(tab: WorkbenchTab): ShellUiState =
    if (tab !in panes) this else copy(floats = floats - tab, order = order - tab, maximizedPane = null).restore(tab)

/** 满额时用新窗口接替指定工具窗，沿用它的位置与浮动状态。 */
internal fun ShellUiState.replace(old: WorkbenchTab, tab: WorkbenchTab): ShellUiState {
    if (old == WorkbenchTab.CHAT || old !in panes || tab in panes) return copy(overflow = null)
    val box = floats[old]
    return copy(
        floats = if (box == null) floats else floats - old + (tab to box),
        minimized = minimized - old, order = order.map { if (it == old) tab else it },
        maximizedPane = null, toolHidden = false, overflow = null, panes = panes.map { if (it == old) tab else it },
    ).let { it.withPanes(it.panes, tab) }
}

/** 待选窗口能否并进已打开的“终端与设备”。 */
internal val ShellUiState.canMerge: Boolean get() = overflow in devicePages && WorkbenchTab.TERMINAL in panes

internal fun ShellUiState.merge(tab: WorkbenchTab): ShellUiState {
    if (tab !in devicePages) return this
    val rest = if (tab in panes) withPanes(panes - tab) else this
    return rest.copy(hubPage = tab, overflow = null).openPane(WorkbenchTab.TERMINAL)
}

/** 回到仅会话的默认布局，不影响弹窗、侧栏等外壳状态。 */
internal fun ShellUiState.defaultLayout(): ShellUiState = applyWorkspaceLayout(WorkspaceLayoutMemory())

// ---- 拖动停靠 ----

internal enum class DockZone { LEFT, RIGHT, TOP, BOTTOM, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

private const val DOCK_ENTER_DP = 44f
private const val DOCK_LEAVE_DP = 64f

/** 指针靠近边缘给半屏，靠近四角给四分之一；已进入时用更大的离开距离，避免边界抖动。 */
internal fun dockZone(x: Float, y: Float, width: Float, height: Float, current: DockZone?): DockZone? {
    if (width <= 0f || height <= 0f) return null
    val reach = if (current == null) DOCK_ENTER_DP else DOCK_LEAVE_DP
    val left = x <= reach; val right = x >= width - reach
    val top = y <= reach; val bottom = y >= height - reach
    if (!left && !right && !top && !bottom) return null
    val nearTop = y <= height * .24f; val nearBottom = y >= height * .76f
    val nearLeft = x <= width * .18f; val nearRight = x >= width * .82f
    return when {
        (left && nearTop) || (top && nearLeft) -> DockZone.TOP_LEFT
        (right && nearTop) || (top && nearRight) -> DockZone.TOP_RIGHT
        (left && nearBottom) || (bottom && nearLeft) -> DockZone.BOTTOM_LEFT
        (right && nearBottom) || (bottom && nearRight) -> DockZone.BOTTOM_RIGHT
        left -> DockZone.LEFT
        right -> DockZone.RIGHT
        top -> DockZone.TOP
        else -> DockZone.BOTTOM
    }
}

/** 一次停靠的网格结果；预览与松手提交使用同一份数据。 */
internal data class DockPlan(val panes: List<WorkbenchTab>, val stacked: Boolean = false, val splitLeft: Boolean = false)

internal fun dockPlan(others: List<WorkbenchTab>, tab: WorkbenchTab, zone: DockZone): DockPlan? {
    val left = zone == DockZone.LEFT || zone == DockZone.TOP_LEFT || zone == DockZone.BOTTOM_LEFT
    return when (others.size) {
        0 -> DockPlan(listOf(tab))
        1 -> when (zone) {
            DockZone.TOP -> DockPlan(listOf(tab, others[0]), stacked = true)
            DockZone.BOTTOM -> DockPlan(listOf(others[0], tab), stacked = true)
            else -> DockPlan(if (left) listOf(tab, others[0]) else listOf(others[0], tab))
        }
        2 -> {
            // 停在某个角时，靠另一侧的窗口占整列，其余一个与它上下相邻。
            val main = if (left) others[1] else others[0]
            val side = if (left) others[0] else others[1]
            when (zone) {
                DockZone.LEFT -> DockPlan(listOf(tab) + others)
                DockZone.RIGHT -> DockPlan(listOf(tab) + others, splitLeft = true)
                DockZone.TOP -> DockPlan(listOf(tab) + others, stacked = true)
                DockZone.BOTTOM -> DockPlan(listOf(tab) + others, stacked = true, splitLeft = true)
                DockZone.TOP_LEFT, DockZone.TOP_RIGHT -> DockPlan(listOf(main, tab, side), splitLeft = left)
                DockZone.BOTTOM_LEFT, DockZone.BOTTOM_RIGHT -> DockPlan(listOf(main, side, tab), splitLeft = left)
            }
        }
        3 -> {
            val index = when (zone) {
                DockZone.TOP_LEFT -> 0
                DockZone.TOP_RIGHT -> 1
                DockZone.BOTTOM_LEFT -> 2
                DockZone.BOTTOM_RIGHT -> 3
                else -> return null
            }
            DockPlan(others.toMutableList().apply { add(index, tab) })
        }
        else -> null
    }
}

internal fun DockPlan.layout(width: Float, height: Float): PaneGridLayout =
    layoutPaneGrid(panes, stacked, splitLeft, .5f, .5f, width, height)

/** 每个窗口都能保住最小尺寸且不需要滚动时，才显示这个停靠目标。 */
internal fun DockPlan.fits(width: Float, height: Float): Boolean {
    val grid = layout(width, height)
    if (grid.contentHeight > height + .5f) return false
    return panes.indices.all { grid.boxes[it].width >= minPaneWidth(panes[it]) - .5f && grid.boxes[it].height >= minPaneHeight(panes[it]) - .5f }
}

internal fun ShellUiState.dockAs(tab: WorkbenchTab, plan: DockPlan): ShellUiState {
    if (tab !in panes || plan.panes.any { it !in panes }) return this
    return copy(floats = floats - tab, order = order - tab, minimized = minimized - tab, maximizedPane = null,
        panes = plan.panes + (panes - plan.panes.toSet()), stacked = plan.stacked, splitLeft = plan.splitLeft,
        splitRatio = .5f, rowRatio = .5f).raised(tab)
}

/** 与一个停靠窗口换位；浮窗换入时，对方接过它原来的浮动位置。 */
internal fun ShellUiState.swap(tab: WorkbenchTab, other: WorkbenchTab): ShellUiState {
    if (tab == other || tab !in panes || other !in panes) return this
    val box = floats[tab]
    val next = panes.map { if (it == tab) other else if (it == other) tab else it }
    return copy(panes = next, maximizedPane = null,
        floats = if (box == null) floats else floats - tab + (other to box),
        order = if (box == null) order else order.map { if (it == tab) other else it }).raised(tab)
}

/** 指针落在其他停靠窗口的中心区域时给出换位对象。 */
internal fun swapTarget(docked: List<WorkbenchTab>, boxes: List<PaneBox>, tab: WorkbenchTab, x: Float, y: Float): WorkbenchTab? =
    docked.withIndex().firstOrNull { (index, other) ->
        val box = boxes.getOrNull(index) ?: return@firstOrNull false
        other != tab && x in (box.left + box.width * .3f)..(box.right - box.width * .3f) &&
            y in (box.top + box.height * .3f)..(box.bottom - box.height * .3f)
    }?.value

// ---- 浮窗几何 ----

/** 把浮窗收进可见范围；键盘弹出或换到小屏时只影响显示，不改写保存的位置。铰链隔开屏幕时整窗留在一侧。 */
internal fun visibleFloat(tab: WorkbenchTab, box: PaneBox, width: Float, height: Float, hinge: PaneBox? = null): PaneBox {
    val w = box.width.coerceAtLeast(minPaneWidth(tab)).coerceAtMost(width)
    val h = box.height.coerceAtLeast(minPaneHeight(tab)).coerceAtMost(height)
    val placed = PaneBox(box.left.coerceIn(0f, (width - w).coerceAtLeast(0f)), box.top.coerceIn(0f, (height - h).coerceAtLeast(0f)), w, h)
    if (hinge == null || placed.right <= hinge.left || placed.left >= hinge.right || placed.bottom <= hinge.top || placed.top >= hinge.bottom) return placed
    return if (hinge.height >= hinge.width) {
        val before = placed.left + w / 2 < hinge.left + hinge.width / 2
        val room = if (before) hinge.left else width - hinge.right
        val fit = w.coerceAtMost(room)
        placed.copy(left = if (before) placed.left.coerceAtMost(hinge.left - fit) else placed.left.coerceAtLeast(hinge.right), width = fit)
    } else {
        val before = placed.top + h / 2 < hinge.top + hinge.height / 2
        val room = if (before) hinge.top else height - hinge.bottom
        val fit = h.coerceAtMost(room)
        placed.copy(top = if (before) placed.top.coerceAtMost(hinge.top - fit) else placed.top.coerceAtLeast(hinge.bottom), height = fit)
    }
}

/** 拖动边角：dx/dy 为 -1、0、1，表示被拖动的边；对边保持不动，且不会小于最小尺寸或超出工作台。 */
internal fun resizeFloat(tab: WorkbenchTab, box: PaneBox, dx: Int, dy: Int, moveX: Float, moveY: Float, width: Float, height: Float): PaneBox {
    val minW = minPaneWidth(tab).coerceAtMost(width); val minH = minPaneHeight(tab).coerceAtMost(height)
    var left = box.left; var right = box.right; var top = box.top; var bottom = box.bottom
    if (dx < 0) left = (left + moveX).coerceIn(0f, (right - minW).coerceAtLeast(0f))
    if (dx > 0) right = (right + moveX).coerceIn((left + minW).coerceAtMost(width), width)
    if (dy < 0) top = (top + moveY).coerceIn(0f, (bottom - minH).coerceAtLeast(0f))
    if (dy > 0) bottom = (bottom + moveY).coerceIn((top + minH).coerceAtMost(height), height)
    return PaneBox(left, top, right - left, bottom - top)
}

/** 新浮窗的默认位置：居中偏右并按已有数量错开。 */
internal fun defaultFloat(tab: WorkbenchTab, index: Int, width: Float, height: Float): PaneBox {
    val w = (width * .46f).coerceIn(minPaneWidth(tab), 620f)
    val h = (height * .62f).coerceIn(minPaneHeight(tab), 640f)
    return visibleFloat(tab, PaneBox((width - w) * .72f + index * 28f, (height - h) * .4f + index * 28f, w, h), width, height)
}

internal val ShellUiState.isPhone: Boolean get() = layoutRatio == DeskRatio.PHONE

/** 拖动中的落点；box 是松手后的真实位置，预览直接使用。 */
internal sealed interface PaneDrop {
    val box: PaneBox
    data class Dock(val zone: DockZone, val plan: DockPlan, override val box: PaneBox) : PaneDrop
    data class Swap(val other: WorkbenchTab, override val box: PaneBox) : PaneDrop
}

internal fun ShellUiState.dropAt(tab: WorkbenchTab, grid: PaneGridLayout, x: Float, y: Float, width: Float, height: Float, current: PaneDrop?): PaneDrop? {
    val others = docked - tab
    var zone = dockZone(x, y, width, height, (current as? PaneDrop.Dock)?.zone)
    // 已有三个停靠窗口时只剩四格，边缘归到最近的角。
    if (others.size == 3 && zone != null) zone = when {
        x < width / 2 -> if (y < height / 2) DockZone.TOP_LEFT else DockZone.BOTTOM_LEFT
        else -> if (y < height / 2) DockZone.TOP_RIGHT else DockZone.BOTTOM_RIGHT
    }
    if (zone != null) {
        val plan = dockPlan(others, tab, zone)?.takeIf { it.fits(width, height) } ?: return null
        return PaneDrop.Dock(zone, plan, plan.layout(width, height).boxes[plan.panes.indexOf(tab)])
    }
    val other = swapTarget(docked, grid.boxes, tab, x, y) ?: return null
    return PaneDrop.Swap(other, grid.boxes[docked.indexOf(other)])
}
