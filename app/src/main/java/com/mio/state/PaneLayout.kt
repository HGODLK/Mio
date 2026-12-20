package com.mio.state

import com.mio.core.model.DeskRatio

internal fun ShellUiState.withPanes(next: List<WorkbenchTab>, focus: WorkbenchTab = activeTab): ShellUiState {
    if (WorkbenchTab.CHAT !in next) return this
    val tools = next - WorkbenchTab.CHAT
    return copy(panes = next, chatCollapsed = false, sidebarOpen = false, workbenchOpen = tools.isNotEmpty(),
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

// ---------------------------------------------------------------------------
// 第五、七章：窗口最小尺寸、分隔线比例、吸附与网格几何（纯逻辑，供 PaneGrid / PaneDivider / 单测共用）
// ---------------------------------------------------------------------------

/** 窗口之间的间隙（dp），与 PaneDividerDefaults.Gap 保持一致。 */
internal const val PANE_GAP_DP = 10f

/** 归一化分割比例的持久化范围；真实可用范围还会被最小窗口尺寸进一步收紧。 */
internal const val PANE_RATIO_MIN = 0.2f
internal const val PANE_RATIO_MAX = 0.8f

/** 拖手靠近 1/3、1/2、2/3 的吸附距离与吸附后脱离距离（dp）。 */
internal const val PANE_SNAP_ENTER_DP = 6f
internal const val PANE_SNAP_DETACH_DP = 10f

/** 三个磁吸点：33.33%、50%、66.67%。 */
internal val PANE_SNAP_TARGETS: List<Float> = listOf(1f / 3f, 0.5f, 2f / 3f)

/** 把任意比例收敛到持久化允许的区间，NaN 视为默认 50:50。 */
internal fun normalizePaneRatio(ratio: Float): Float =
    if (ratio.isNaN()) 0.5f else ratio.coerceIn(PANE_RATIO_MIN, PANE_RATIO_MAX)

/**
 * 单个窗口的最小尺寸（dp）。
 * 会话 360×300，浏览器/文件/文档 320×260，终端 320×220。
 */
internal fun minPaneWidth(tab: WorkbenchTab): Float = when (tab) {
    WorkbenchTab.CHAT -> 360f
    WorkbenchTab.BROWSER, WorkbenchTab.CODE, WorkbenchTab.DOCUMENTS, WorkbenchTab.OFFICE, WorkbenchTab.TERMINAL -> 320f
}

internal fun minPaneHeight(tab: WorkbenchTab): Float = when (tab) {
    WorkbenchTab.CHAT -> 300f
    WorkbenchTab.TERMINAL -> 220f
    WorkbenchTab.BROWSER, WorkbenchTab.CODE, WorkbenchTab.DOCUMENTS, WorkbenchTab.OFFICE -> 260f
}

/** 空间不足时优先保证哪一侧：会话所在的一侧优先，其次按比例压缩。 */
internal enum class SplitPriority { LEADING, TRAILING, EVEN }

internal fun splitPriority(leading: Collection<WorkbenchTab>, trailing: Collection<WorkbenchTab>): SplitPriority = when {
    WorkbenchTab.CHAT in leading -> SplitPriority.LEADING
    WorkbenchTab.CHAT in trailing -> SplitPriority.TRAILING
    else -> SplitPriority.EVEN
}

/**
 * 某一轴向上分隔位置的允许区间（dp）。
 * - 空间足够：两侧都至少保留各自最小尺寸；
 * - 空间不足：会话所在侧保留最小尺寸，另一侧可以继续被压缩到 0；
 * - 两侧都没有会话：按最小尺寸比例等比压缩。
 */
internal data class SplitLimits(
    /** 可分配的总长度（已扣除窗口间隙）。 */
    val usable: Float,
    val minPosition: Float,
    val maxPosition: Float,
) {
    fun clamp(position: Float): Float = position.coerceIn(minPosition, maxPosition)

    val minRatio: Float get() = if (usable > 0f) minPosition / usable else 0.5f
    val maxRatio: Float get() = if (usable > 0f) maxPosition / usable else 0.5f

    /** 把几何上的分隔位置还原为归一化比例，用于拖手拖动起始点与吸附判定。 */
    fun ratioAt(position: Float): Float = if (usable > 0f) clamp(position) / usable else 0.5f
}

internal fun splitLimits(usable: Float, leadingMin: Float, trailingMin: Float, priority: SplitPriority): SplitLimits {
    if (usable <= 0f || !usable.isFinite()) return SplitLimits(0f, 0f, 0f)
    val lead = leadingMin.coerceAtLeast(0f)
    val trail = trailingMin.coerceAtLeast(0f)
    return when {
        usable >= lead + trail -> SplitLimits(usable, lead, usable - trail)
        priority == SplitPriority.LEADING -> SplitLimits(usable, lead.coerceAtMost(usable), usable)
        priority == SplitPriority.TRAILING -> SplitLimits(usable, 0f, (usable - trail).coerceAtLeast(0f))
        else -> {
            val sum = (lead + trail).coerceAtLeast(1f)
            val scale = usable / sum
            SplitLimits(usable, lead * scale, usable - trail * scale)
        }
    }
}

internal enum class PaneDividerAxis { VERTICAL, HORIZONTAL }

/** 一个窗口在网格中的位置与尺寸（dp，相对工作台内容区左上角）。 */
internal data class PaneBox(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/** 分隔线拖手的中心点（dp）。VERTICAL 为左右窗之间的竖向拖手，HORIZONTAL 为上下窗之间的横向拖手。 */
internal data class PaneDividerSpec(
    val axis: PaneDividerAxis,
    val centerX: Float,
    val centerY: Float,
)

internal data class PaneGridLayout(
    /** 网格内容高度；竖向空间不足时大于视口高度，由外层滚动承接。 */
    val contentHeight: Float,
    val boxes: List<PaneBox>,
    val dividers: List<PaneDividerSpec>,
    val horizontalLimits: SplitLimits,
    val verticalLimits: SplitLimits,
    /** 几何上实际生效的左右分割位置与比例（可能因最小尺寸被夹紧）。 */
    val left: Float,
    val horizontalRatio: Float,
    /** 几何上实际生效的上下分割位置与比例。 */
    val top: Float,
    val verticalRatio: Float,
)

/** 网格在多行布局时至少需要的内容高度：每行取该行窗口的最大最小高度，再加窗口间隙。 */
internal fun paneGridMinHeight(panes: List<WorkbenchTab>, stacked: Boolean): Float {
    val rowHeight: (List<WorkbenchTab>) -> Float = { row -> row.maxOfOrNull(::minPaneHeight) ?: 0f }
    return when {
        panes.size >= 4 -> rowHeight(listOf(panes[0], panes[1])) + rowHeight(listOf(panes[2], panes[3])) + PANE_GAP_DP
        panes.size == 3 -> rowHeight(listOf(panes[1])) + rowHeight(listOf(panes[2])) + PANE_GAP_DP
        panes.size == 2 && stacked -> rowHeight(listOf(panes[0])) + rowHeight(listOf(panes[1])) + PANE_GAP_DP
        else -> 0f
    }
}

/**
 * 计算两窗/三窗/四窗的窗口矩形与拖手位置。
 *
 * 三窗：`splitLeft` 表示上下分栏的一对窗口位于左侧（index 0 单独一窗在右侧）；水平拖手只落在分栏侧。
 * 四窗：2×2 网格，`index = 列 + 行 * 2`；竖向拖手放在上排中心、横向拖手放在左列中心，避开交叉点互不重叠。
 */
internal fun layoutPaneGrid(
    panes: List<WorkbenchTab>,
    stacked: Boolean,
    splitLeft: Boolean,
    splitRatio: Float,
    rowRatio: Float,
    width: Float,
    viewportHeight: Float,
    gap: Float = PANE_GAP_DP,
): PaneGridLayout {
    val safeWidth = width.coerceAtLeast(0f)
    val safeViewport = viewportHeight.coerceAtLeast(0f)
    val ratioH = normalizePaneRatio(splitRatio)
    val ratioV = normalizePaneRatio(rowRatio)
    val hasRows = panes.size >= 3 || (panes.size == 2 && stacked)
    val contentHeight = if (hasRows) maxOf(safeViewport, paneGridMinHeight(panes, stacked)) else safeViewport
    val usableW = (safeWidth - gap).coerceAtLeast(0f)
    val usableH = (contentHeight - gap).coerceAtLeast(0f)
    val fullW = SplitLimits(usableW, 0f, usableW)
    val fullH = SplitLimits(usableH, 0f, usableH)
    if (panes.isEmpty()) {
        return PaneGridLayout(contentHeight, emptyList(), emptyList(), fullW, fullH, 0f, ratioH, 0f, ratioV)
    }

    val boxes = MutableList(panes.size) { PaneBox(0f, 0f, safeWidth, contentHeight) }
    val dividers = mutableListOf<PaneDividerSpec>()

    when {
        panes.size == 1 -> {
            return PaneGridLayout(contentHeight, boxes, dividers, fullW, fullH, 0f, ratioH, 0f, ratioV)
        }

        panes.size == 2 && stacked -> {
            val limits = splitLimits(usableH, minPaneHeight(panes[0]), minPaneHeight(panes[1]), splitPriority(listOf(panes[0]), listOf(panes[1])))
            val top = limits.clamp(usableH * ratioV)
            boxes[0] = PaneBox(0f, 0f, safeWidth, top)
            boxes[1] = PaneBox(0f, top + gap, safeWidth, (contentHeight - top - gap).coerceAtLeast(0f))
            dividers += PaneDividerSpec(PaneDividerAxis.HORIZONTAL, safeWidth / 2f, top + gap / 2f)
            return PaneGridLayout(contentHeight, boxes, dividers, fullW, limits, 0f, ratioH, top, limits.ratioAt(top))
        }

        panes.size == 2 -> {
            val limits = splitLimits(usableW, minPaneWidth(panes[0]), minPaneWidth(panes[1]), splitPriority(listOf(panes[0]), listOf(panes[1])))
            val left = limits.clamp(usableW * ratioH)
            boxes[0] = PaneBox(0f, 0f, left, contentHeight)
            boxes[1] = PaneBox(left + gap, 0f, (safeWidth - left - gap).coerceAtLeast(0f), contentHeight)
            dividers += PaneDividerSpec(PaneDividerAxis.VERTICAL, left + gap / 2f, contentHeight / 2f)
            return PaneGridLayout(contentHeight, boxes, dividers, limits, fullH, left, limits.ratioAt(left), 0f, ratioV)
        }

        panes.size == 3 -> {
            // splitLeft = 上下分栏的一对窗口在左侧；index 0 单独一窗在另一侧。
            val leftTabs = if (splitLeft) listOf(panes[1], panes[2]) else listOf(panes[0])
            val rightTabs = if (splitLeft) listOf(panes[0]) else listOf(panes[1], panes[2])
            val hLimits = splitLimits(usableW, leftTabs.maxOf(::minPaneWidth), rightTabs.maxOf(::minPaneWidth), splitPriority(leftTabs, rightTabs))
            val left = hLimits.clamp(usableW * ratioH)
            val rightX = left + gap
            val rightWidth = (safeWidth - left - gap).coerceAtLeast(0f)
            val vLimits = splitLimits(usableH, minPaneHeight(panes[1]), minPaneHeight(panes[2]), splitPriority(listOf(panes[1]), listOf(panes[2])))
            val top = vLimits.clamp(usableH * ratioV)
            if (splitLeft) {
                boxes[0] = PaneBox(rightX, 0f, rightWidth, contentHeight)
                boxes[1] = PaneBox(0f, 0f, left, top)
                boxes[2] = PaneBox(0f, top + gap, left, (contentHeight - top - gap).coerceAtLeast(0f))
                dividers += PaneDividerSpec(PaneDividerAxis.VERTICAL, left + gap / 2f, contentHeight / 2f)
                // 水平拖手只落在左侧上下分栏这一列
                dividers += PaneDividerSpec(PaneDividerAxis.HORIZONTAL, left / 2f, top + gap / 2f)
            } else {
                boxes[0] = PaneBox(0f, 0f, left, contentHeight)
                boxes[1] = PaneBox(rightX, 0f, rightWidth, top)
                boxes[2] = PaneBox(rightX, top + gap, rightWidth, (contentHeight - top - gap).coerceAtLeast(0f))
                dividers += PaneDividerSpec(PaneDividerAxis.VERTICAL, left + gap / 2f, contentHeight / 2f)
                // 水平拖手只落在右侧上下分栏这一列
                dividers += PaneDividerSpec(PaneDividerAxis.HORIZONTAL, rightX + rightWidth / 2f, top + gap / 2f)
            }
            return PaneGridLayout(contentHeight, boxes, dividers, hLimits, vLimits, left, hLimits.ratioAt(left), top, vLimits.ratioAt(top))
        }

        else -> {
            // 四窗（以及极端情况下的更多窗口）：2 列 × 2 行取前四个，index = 列 + 行 * 2。
            val leftTabs = listOf(panes[0], panes[2])
            val rightTabs = listOf(panes[1], panes[3])
            val topTabs = listOf(panes[0], panes[1])
            val bottomTabs = listOf(panes[2], panes[3])
            val hLimits = splitLimits(usableW, leftTabs.maxOf(::minPaneWidth), rightTabs.maxOf(::minPaneWidth), splitPriority(leftTabs, rightTabs))
            val left = hLimits.clamp(usableW * ratioH)
            val rightX = left + gap
            val rightWidth = (safeWidth - left - gap).coerceAtLeast(0f)
            val vLimits = splitLimits(usableH, topTabs.maxOf(::minPaneHeight), bottomTabs.maxOf(::minPaneHeight), splitPriority(topTabs, bottomTabs))
            val top = vLimits.clamp(usableH * ratioV)
            val bottomY = top + gap
            val bottomHeight = (contentHeight - top - gap).coerceAtLeast(0f)
            boxes[0] = PaneBox(0f, 0f, left, top)
            boxes[1] = PaneBox(rightX, 0f, rightWidth, top)
            boxes[2] = PaneBox(0f, bottomY, left, bottomHeight)
            boxes[3] = PaneBox(rightX, bottomY, rightWidth, bottomHeight)
            // 交叉点避让：竖向拖手放在上排垂直中心，横向拖手放在左列水平中心，互不重叠。
            dividers += PaneDividerSpec(PaneDividerAxis.VERTICAL, left + gap / 2f, top / 2f)
            dividers += PaneDividerSpec(PaneDividerAxis.HORIZONTAL, left / 2f, top + gap / 2f)
            return PaneGridLayout(contentHeight, boxes, dividers, hLimits, vLimits, left, hLimits.ratioAt(left), top, vLimits.ratioAt(top))
        }
    }
}

/** 拖手当前已吸附到的目标；仅当比例恰好等于某个磁吸点时才视为“已吸附”，用于 10dp 脱离迟滞。 */
internal fun snapTargetOf(ratio: Float): Float? =
    PANE_SNAP_TARGETS.firstOrNull { kotlin.math.abs(ratio - it) < 1e-4f }

internal data class SplitDragResult(val ratio: Float, val snapTarget: Float?)

/**
 * 把拖动产生的原始比例解析为最终比例：
 * 1. 先约束到持久化范围与最小窗口尺寸允许区间；
 * 2. 未吸附时，距 33.33% / 50% / 66.67% 不超过 6dp 即吸附；
 * 3. 已吸附时，需离开目标超过 10dp 才脱离，避免在吸附点附近抖动。
 */
internal fun resolveSplitDrag(
    rawRatio: Float,
    usable: Float,
    activeSnap: Float?,
    limits: SplitLimits,
): SplitDragResult {
    if (usable <= 0f || !usable.isFinite()) return SplitDragResult(limits.clamp(0f), null)
    val raw = normalizePaneRatio(rawRatio).coerceIn(limits.minRatio, limits.maxRatio)
    if (activeSnap != null) {
        val snapped = activeSnap.coerceIn(limits.minRatio, limits.maxRatio)
        if (kotlin.math.abs(raw - snapped) * usable <= PANE_SNAP_DETACH_DP) {
            return SplitDragResult(snapped, activeSnap)
        }
        // 已脱离旧目标：继续检查是否已进入另一个磁吸点（正常情况下磁吸点间距远大于 10dp，不会发生）。
        val next = nearestSnap(raw, usable, PANE_SNAP_ENTER_DP)
        return if (next != null) SplitDragResult(next.coerceIn(limits.minRatio, limits.maxRatio), next)
        else SplitDragResult(raw, null)
    }
    val target = nearestSnap(raw, usable, PANE_SNAP_ENTER_DP)
    return if (target != null) SplitDragResult(target.coerceIn(limits.minRatio, limits.maxRatio), target)
    else SplitDragResult(raw, null)
}

private fun nearestSnap(ratio: Float, usable: Float, maxDistanceDp: Float): Float? =
    PANE_SNAP_TARGETS
        .filter { kotlin.math.abs(ratio - it) * usable <= maxDistanceDp }
        .minByOrNull { kotlin.math.abs(ratio - it) }