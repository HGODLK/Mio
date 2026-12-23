package com.mio.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mio.AppGraph
import com.mio.state.*
import com.mio.core.model.DeskLayoutMode
import com.mio.motion.deskSpring
import com.mio.motion.deskTween
import com.mio.ui.components.DeskGlassDefaults
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.ChatPane
import com.mio.ui.components.deskPanel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** 关闭窗口后残留的非交互旧画面：直接复用刚录下的图层，不重新组合页面原生组件。 */
private class PaneGhost(
    val id: Long,
    val tab: WorkbenchTab,
    val box: PaneBox,
    val layer: GraphicsLayer,
    val slot: Int,
)

@Composable
internal fun PaneGrid(graph: AppGraph, mode: DeskLayoutMode) {
    val state by graph.shell.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        WindowShelf(graph, state)
        GridContent(graph, mode, state)
    }
}

@Composable
private fun GridContent(graph: AppGraph, mode: DeskLayoutMode, state: com.mio.state.ShellUiState) {
    // 全部已打开窗口都保留组合；最小化只是不放置，终端、网页和编辑器不会被重建。
    val panes = state.panes
    val docked = state.docked
    var closing by remember(panes) { mutableStateOf(emptySet<WorkbenchTab>()) }
    val palette = LocalDeskPalette.current
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf<WorkbenchTab?>(null) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var drop by remember { mutableStateOf<PaneDrop?>(null) }
    var resizing by remember { mutableStateOf<Pair<WorkbenchTab, PaneBox>?>(null) }
    var dividerDrag by remember(panes) { mutableStateOf<PaneDividerAxis?>(null) }
    var settling by remember { mutableStateOf(false) }
    var fastRelease by remember { mutableStateOf(false) }
    val stacked = docked.size in 2..3 && state.stacked
    val latest by rememberUpdatedState(state)
    val scope = rememberCoroutineScope()
    val hingePx = rememberHinge()
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }

    // 固定八个图层槽位（最多四窗 + 四个退出残影）：活跃窗口各占一个，退出时旧图层留给淡出残影，待动画结束再回收。
    val layer0 = rememberGraphicsLayer()
    val layer1 = rememberGraphicsLayer()
    val layer2 = rememberGraphicsLayer()
    val layer3 = rememberGraphicsLayer()
    val layer4 = rememberGraphicsLayer()
    val layer5 = rememberGraphicsLayer()
    val layer6 = rememberGraphicsLayer()
    val layer7 = rememberGraphicsLayer()
    val layers = listOf(layer0, layer1, layer2, layer3, layer4, layer5, layer6, layer7)
    val slotByTab = remember { mutableMapOf<WorkbenchTab, Int>() }
    val ghostSlots = remember { mutableSetOf<Int>() }
    var previousSlots by remember { mutableStateOf<Map<WorkbenchTab, Int>>(emptyMap()) }
    var ghosts by remember { mutableStateOf<List<PaneGhost>>(emptyList()) }
    val ghostIds = remember { longArrayOf(0L) }
    val seenTabs = remember { mutableSetOf(WorkbenchTab.CHAT) }
    val lastBoxes = remember { mutableMapOf<WorkbenchTab, PaneBox>() }
    val lastShown = remember { mutableSetOf<WorkbenchTab>() }

    // 槽位分配：已退出但尚未淡完的槽位先保留，避免新旧画面共用同一图层；必要时收回最旧的残影。
    val activeSet = panes.toSet()
    slotByTab.keys.retainAll(activeSet)
    val pendingGhostSlots = previousSlots.filterKeys { it !in activeSet }.values.toSet()
    for (tab in panes) {
        if (tab in slotByTab) continue
        val used = slotByTab.values.toSet() + ghostSlots + pendingGhostSlots
        val slot = (0 until 8).firstOrNull { it !in used }
            ?: (0 until 8).firstOrNull { it !in slotByTab.values.toSet() + ghostSlots }
        if (slot != null) slotByTab[tab] = slot
    }
    panes.firstOrNull()?.let { first ->
        val fallback = slotByTab[first] ?: 0
        for (tab in panes) if (tab !in slotByTab) slotByTab[tab] = fallback
    }

    // 退出的窗口生成一层不可交互的旧画面残影，淡出结束后移除；不重新挂载页面内容。
    LaunchedEffect(panes) {
        val removed = previousSlots.keys.filter { it !in activeSet }
        if (removed.isNotEmpty()) {
            val liveSlots = slotByTab.values.toSet()
            val fresh = removed.mapNotNull { tab ->
                val slot = previousSlots[tab] ?: return@mapNotNull null
                if (slot in liveSlots || slot in ghostSlots) return@mapNotNull null
                val box = lastBoxes[tab]?.takeIf { tab in lastShown } ?: return@mapNotNull null
                ghostSlots.add(slot)
                seenTabs.remove(tab)
                PaneGhost(++ghostIds[0], tab, box, layers[slot], slot)
            }
            if (fresh.isNotEmpty()) ghosts = ghosts + fresh
        }
        previousSlots = slotByTab.toMap()
    }
    LaunchedEffect(state) {
        lastShown.clear()
        panes.filterTo(lastShown) { state.isShown(it) }
    }

    if (settling) {
        LaunchedEffect(settling) {
            delay(420)
            settling = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
        val w = maxWidth
        val viewportHeight = maxHeight
        // 两窗/三窗/四窗的矩形、拖手位置、最小尺寸约束全部由纯逻辑计算，便于单测覆盖。
        val layout = layoutPaneGrid(
            panes = docked,
            stacked = stacked,
            splitLeft = state.splitLeft,
            splitRatio = state.splitRatio,
            rowRatio = state.rowRatio,
            width = w.value,
            viewportHeight = viewportHeight.value,
            gap = PaneDividerDefaults.Gap.value,
        )
        val h = layout.contentHeight.dp
        val safeW = w.value.coerceAtLeast(1f)
        val safeH = layout.contentHeight.coerceAtLeast(1f)
        val scroll = rememberScrollState()
        val maximized = state.maximizedPane?.takeIf { it in panes && panes.size > 1 }
        val maxActive = maximized != null
        // 松手按抬手速度选择弹簧刚度，其余用统一缓动；分隔线拖动时直接跟手。
        val moveSpec: AnimationSpec<PaneBox> =
            if (settling) deskSpring(if (fastRelease) WorkbenchMotion.SETTLE_FAST_STIFFNESS else WorkbenchMotion.SETTLE_SLOW_STIFFNESS)
            else deskTween(WorkbenchMotion.REFLOW_MILLIS)
        val hinge = hingePx?.let { px ->
            val origin = root?.takeIf { it.isAttached }?.positionInWindow() ?: Offset.Zero
            with(density) { PaneBox((px.left - origin.x).toDp().value, (px.top - origin.y).toDp().value, px.width.toDp().value, px.height.toDp().value) }
        }
        SideEffect { graph.shell.area = safeW to viewportHeight.value }
        val scrollDp = with(density) { scroll.value.toDp().value }
        fun boxOf(tab: WorkbenchTab): PaneBox = when {
            tab == maximized -> PaneBox(0f, scrollDp, safeW, viewportHeight.value)
            !state.isShown(tab) -> lastBoxes[tab] ?: PaneBox(0f, 0f, safeW, safeH)
            // 浮窗按可视区定位，网格需要滚动时也不会跟着跑出屏幕。
            tab in state.floats -> visibleFloat(tab, state.floats.getValue(tab), safeW, viewportHeight.value, hinge).let { it.copy(top = it.top + scrollDp) }
            else -> layout.boxes.getOrElse(docked.indexOf(tab)) { PaneBox(0f, 0f, safeW, safeH) }
        }
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.fillMaxWidth().height(h).onGloballyPositioned { root = it }) {
                panes.forEachIndexed { index, tab ->
                    key(tab) {
                        val shown = state.isShown(tab)
                        val maximizedHere = tab == maximized
                        val floating = tab in state.floats
                        val target = boxOf(tab)
                        SideEffect { if (shown && !maximizedHere) lastBoxes[tab] = target }
                        // 位置与尺寸合成一个动画值，只在布局阶段读取，不逐帧重组窗口内容。
                        val rect = remember { Animatable(target, PaneBoxConverter) }
                        LaunchedEffect(target, dividerDrag != null) {
                            if (dividerDrag != null) rect.snapTo(target)
                            else if (rect.value != target) rect.animateTo(target, moveSpec)
                        }
                        val visible = remember { Animatable(if (seenTabs.add(tab)) 0f else 1f) }
                        LaunchedEffect(shown) {
                            visible.animateTo(if (shown) 1f else 0f, deskTween(if (shown) WorkbenchMotion.ENTER_MILLIS else WorkbenchMotion.EXIT_MILLIS))
                        }
                        val placed by remember { derivedStateOf { visible.value > .01f } }
                        val dimmed by animateFloatAsState(
                            targetValue = if (maxActive && !maximizedHere) 0f else if (tab in closing) .55f else 1f,
                            animationSpec = deskTween(200),
                            label = "非最大化窗口淡出",
                        )
                        val moving = dragging == tab
                        val lift = animateFloatAsState(if (moving) 1f else 0f, deskTween(140), label = "拖动抬起")
                        val slot = slotByTab[tab] ?: index.coerceIn(0, 7)
                        val layer = layers[slot]
                        val tracker = remember { VelocityTracker() }
                        fun release(commit: Boolean) {
                            val moved = with(density) { (pointer - dragStart).let { Offset(it.x.toDp().value, it.y.toDp().value) } }
                            val result = drop
                            val speed = tracker.calculateVelocity().let { hypot(it.x, it.y) } / density.density
                            scope.launch {
                                // 先把图层位移并入真实位置再提交，松手瞬间没有跳动。
                                val from = rect.value.copy(left = rect.value.left + moved.x, top = rect.value.top + moved.y)
                                rect.snapTo(from)
                                dragging = null
                                drop = null
                                fastRelease = speed >= WorkbenchMotion.FAST_RELEASE_DP_PER_SECOND
                                settling = true
                                val far = hypot(moved.x, moved.y) >= 24f
                                when {
                                    commit && result is PaneDrop.Dock -> graph.shell.dockPane(tab, result.plan)
                                    commit && result is PaneDrop.Swap -> graph.shell.swapPane(tab, result.other)
                                    commit && (far || floating) -> graph.shell.floatPane(tab, if (floating) from.copy(top = from.top - scrollDp)
                                        else undocked(tab, from.copy(top = from.top - scrollDp), with(density) { pointer.x.toDp().value }, safeW, viewportHeight.value))
                                }
                                // 停靠结果与原位置相同时目标不变，需要主动归位。
                                delay(40)
                                if (dragging == null && rect.targetValue == from) rect.animateTo(boxOf(tab), moveSpec)
                            }
                        }
                        val title = if (panes.size == 1 || maxActive) {
                            if (panes.size == 1) Modifier else Modifier.pointerInput(tab) { detectTapGestures(onDoubleTap = { graph.shell.toggleMaximized(tab) }) }
                        } else Modifier.windowTitle({ root },
                            onStart = { point ->
                                dragStart = point; pointer = point; drop = null; dragging = tab
                                tracker.resetTracking()
                            },
                            onMove = { point ->
                                pointer = point
                                tracker.addPosition(android.os.SystemClock.uptimeMillis(), point)
                                val px = with(density) { point.x.toDp().value }
                                val py = with(density) { point.y.toDp().value }
                                drop = latest.dropAt(tab, layout, px, if (layout.contentHeight > viewportHeight.value) py - scrollDp else py, safeW, viewportHeight.value, drop)
                            },
                            onEnd = { release(true) },
                            onCancel = { release(false) },
                            onDoubleTap = { graph.shell.toggleMaximized(tab) },
                        )
                        Column(Modifier.layout { measurable, _ ->
                            // 在测量阶段读取尺寸，避免每帧重组整棵工作台。
                            val now = rect.value
                            val child = measurable.measure(Constraints.fixed(now.width.dp.roundToPx().coerceAtLeast(0), now.height.dp.roundToPx().coerceAtLeast(0)))
                            layout(child.width, child.height) { if (shown || placed) child.place(now.left.dp.roundToPx(), now.top.dp.roundToPx()) }
                        }.zIndex(when {
                            moving -> 5f
                            maximizedHere -> 4f
                            floating -> 2f + state.order.indexOf(tab) * .1f
                            else -> 0f
                        }).graphicsLayer {
                            val e = visible.value.coerceIn(0f, 1f)
                            val direction = toolEnterDirection(tab)
                            alpha = e * dimmed * (1f - .1f * lift.value)
                            val scale = (.98f + .02f * e) * (1f - .02f * lift.value)
                            scaleX = scale
                            scaleY = scale
                            val slide = (1f - e) * WorkbenchMotion.ENTER_OFFSET_DP.dp.toPx()
                            val drag = if (dragging == tab) pointer - dragStart else Offset.Zero
                            translationX = drag.x + if (direction == 2 || !shown) 0f else slide * direction
                            // 最小化时朝上方的窗口列表收起。
                            translationY = drag.y + if (!shown) -slide else if (direction == 2) slide else 0f
                            // 投影只在图形层变化，不触发布局。
                            shape = RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius)
                            shadowElevation = (if (floating) 10.dp.toPx() else 0f) * e + WorkbenchMotion.LIFT_SHADOW_DP.dp.toPx() * lift.value
                        }.drawWithContent {
                            // 每帧把窗口当前画面记到固定图层，关闭时直接用最后一帧做非交互退出残影。
                            layer.record { this@drawWithContent.drawContent() }
                            drawLayer(layer)
                        }.pointerInput(tab) {
                            // 按下即置前，不消费事件，窗口内容照常响应。
                            awaitPointerEventScope {
                                while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) graph.shell.focusPane(tab)
                            }
                        }.deskPanel()) {
                            when (tab) {
                                WorkbenchTab.CHAT -> ChatPane(graph, mode, Modifier.fillMaxSize(), title, showMaximize = panes.size > 1)
                                WorkbenchTab.TERMINAL -> ToolPane(graph, tab, title)
                                else -> {
                                    WindowHeader(graph, tab, title)
                                    ToolPane(graph, tab)
                                }
                            }
                        }
                        if (floating && shown && !maxActive && !moving) Box(Modifier.zIndex(2.05f + state.order.indexOf(tab) * .1f)) {
                            ResizeHandles(target,
                                onStart = { graph.shell.focusPane(tab); resizing = tab to target },
                                onMove = { dx, dy, by -> resizing = tab to resizeFloat(tab, target.copy(top = target.top - scrollDp), dx, dy, by.x, by.y, safeW, viewportHeight.value).let { it.copy(top = it.top + scrollDp) } },
                                onEnd = {
                                    resizing?.let { (_, box) -> graph.shell.floatPane(tab, box.copy(top = box.top - scrollDp)) }
                                    resizing = null
                                },
                                onCancel = { resizing = null })
                        }
                    }
                }
                // 最大化时用透明层挡住下方窗口，避免隐藏窗口仍接收触摸。
                if (maxActive) {
                    Box(Modifier.matchParentSize().zIndex(3f).pointerInput(maximized) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            }
                        }
                    })
                }
                // 落位预览与缩放轮廓共用一层，松手后随窗口一起归位。
                PanePreview { resizing?.second ?: drop?.box?.let { it.copy(top = it.top + scrollDp) } }
                // 拖手覆盖在窗口间隙上：三窗水平拖手只在分栏侧，四窗拖手避开交叉点（见 layoutPaneGrid）。
                if (!maxActive) layout.dividers.forEach { divider ->
                    val horizontalSplit = divider.axis == PaneDividerAxis.VERTICAL
                    key(divider.axis) {
                        PaneDivider(
                            axis = divider.axis,
                            centerX = divider.centerX.dp,
                            centerY = divider.centerY.dp,
                            usable = if (horizontalSplit) layout.horizontalLimits.usable else layout.verticalLimits.usable,
                            limits = if (horizontalSplit) layout.horizontalLimits else layout.verticalLimits,
                            ratio = if (horizontalSplit) layout.horizontalRatio else layout.verticalRatio,
                            onDragStart = { dividerDrag = divider.axis },
                            onDrag = { ratio, raw ->
                                closing = layout.collapseTargets(docked, divider.axis, raw)
                                if (horizontalSplit) graph.shell.previewSplitRatio(ratio) else graph.shell.previewRowRatio(ratio)
                            },
                            onDragEnd = { ratio ->
                                dividerDrag = null
                                if (closing.isNotEmpty()) graph.shell.collapsePanes(closing, divider.axis)
                                else if (horizontalSplit) graph.shell.commitSplitRatio(ratio) else graph.shell.commitRowRatio(ratio)
                                closing = emptySet()
                            },
                            onReset = {
                                dividerDrag = null
                                if (horizontalSplit) graph.shell.commitSplitRatio(0.5f) else graph.shell.commitRowRatio(0.5f)
                            },
                        )
                    }
                }
                if (dragging != null) Text(dragging!!.label + when (val now = drop) {
                    is PaneDrop.Swap -> " · 与${now.other.label}换位"
                    is PaneDrop.Dock -> " · 停靠"
                    null -> " · 浮动"
                }, color = palette.textPrimary, modifier = Modifier.align(Alignment.TopStart)
                    .offset { IntOffset(pointer.x.toInt() + 14.dp.roundToPx(), pointer.y.toInt() + 14.dp.roundToPx()) }.zIndex(6f)
                    .background(palette.high, RoundedCornerShape(DeskGlassDefaults.ThreadSelectedCornerRadius)).padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
        // 退出残影：只绘制关闭前录下的图层并淡出，不组合任何原生页面，也不接收输入与无障碍焦点。
        ghosts.forEach { ghost ->
            key(ghost.id) {
                val fade = remember { Animatable(1f) }
                LaunchedEffect(ghost.id) {
                    fade.animateTo(0f, deskTween(WorkbenchMotion.EXIT_MILLIS))
                    ghosts = ghosts.filterNot { it.id == ghost.id }
                    ghostSlots.remove(ghost.slot)
                }
                Box(
                    Modifier
                        .offset { IntOffset(ghost.box.left.dp.roundToPx(), ghost.box.top.dp.roundToPx()) }
                        .layout { measurable, _ ->
                            val child = measurable.measure(Constraints.fixed(ghost.box.width.dp.roundToPx().coerceAtLeast(0), ghost.box.height.dp.roundToPx().coerceAtLeast(0)))
                            layout(child.width, child.height) { child.place(0, 0) }
                        }
                        .zIndex(2.5f)
                        .graphicsLayer {
                            val a = fade.value.coerceIn(0f, 1f)
                            alpha = a
                            scaleX = .985f + .015f * a
                            scaleY = scaleX
                            translationY = (1f - a) * 8.dp.toPx()
                        }
                        .drawWithContent { drawLayer(ghost.layer) }
                        .clearAndSetSemantics { },
                ) {}
            }
        }
    }
}
