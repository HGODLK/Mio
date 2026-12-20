package com.mio.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FullscreenExit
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mio.AppGraph
import com.mio.core.model.DeskLayoutMode
import com.mio.motion.deskSpring
import com.mio.motion.deskTween
import com.mio.state.collapseTargets
import com.mio.state.PaneBox
import com.mio.state.PaneDividerAxis
import com.mio.state.PaneDrop
import com.mio.state.WorkbenchTab
import com.mio.state.layoutPaneGrid
import com.mio.state.paneDrop
import com.mio.ui.components.DeskGlassDefaults
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.ChatPane
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.deskPanel
import kotlinx.coroutines.delay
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
        androidx.compose.animation.AnimatedVisibility(visible = state.chatCollapsed) {
            androidx.compose.material3.TextButton(onClick = graph.shell::revealChat, modifier = Modifier.height(36.dp)) {
                Text("返回会话", fontSize = DeskType.caption)
            }
        }
        GridContent(graph, mode, state)
    }
}

@Composable
private fun GridContent(graph: AppGraph, mode: DeskLayoutMode, state: com.mio.state.ShellUiState) {
    val panes = if (state.chatCollapsed) state.panes - WorkbenchTab.CHAT else state.panes
    var closing by remember(panes) { mutableStateOf(emptySet<WorkbenchTab>()) }
    val palette = LocalDeskPalette.current
    val density = LocalDensity.current
    var dragging by remember(panes) { mutableStateOf<WorkbenchTab?>(null) }
    var drop by remember(panes) { mutableStateOf(PaneDrop(-1)) }
    var dividerDrag by remember(panes) { mutableStateOf<PaneDividerAxis?>(null) }
    var settling by remember { mutableStateOf(false) }
    var fastRelease by remember { mutableStateOf(false) }
    val target = drop.index
    val stacked = panes.size == 2 && state.stacked
    var cursor by remember { mutableStateOf(Offset.Zero) }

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
                val box = lastBoxes[tab] ?: return@mapNotNull null
                ghostSlots.add(slot)
                seenTabs.remove(tab)
                PaneGhost(++ghostIds[0], tab, box, layers[slot], slot)
            }
            if (fresh.isNotEmpty()) ghosts = ghosts + fresh
        }
        previousSlots = slotByTab.toMap()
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
            panes = panes,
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
        val widthPx = with(density) { w.toPx() }
        val heightPx = with(density) { h.toPx() }
        val scroll = rememberScrollState()
        val maximized = state.maximizedPane?.takeIf { it in panes && panes.size > 1 }
        val maxActive = maximized != null
        // 分隔线拖动与旋转适配期间直接跟手；松手按抬手速度选择弹簧刚度，其余用统一缓动。
        val moveSpec: AnimationSpec<Dp> = when {
            dividerDrag != null -> snap<Dp>()
            settling -> deskSpring<Dp>(if (fastRelease) WorkbenchMotion.SETTLE_FAST_STIFFNESS else WorkbenchMotion.SETTLE_SLOW_STIFFNESS)
            else -> deskTween(WorkbenchMotion.REFLOW_MILLIS)
        }
        val sizeSpec: AnimationSpec<Dp> = when {
            dividerDrag != null -> snap<Dp>()
            settling -> deskSpring<Dp>(if (fastRelease) WorkbenchMotion.SETTLE_FAST_STIFFNESS else WorkbenchMotion.SETTLE_SLOW_STIFFNESS)
            else -> deskTween(WorkbenchMotion.REFLOW_MILLIS)
        }
        // 记录每个窗口最近的落位矩形，供退出残影与落位预览复用。
        panes.forEachIndexed { index, tab ->
            lastBoxes[tab] = layout.boxes.getOrElse(index) { PaneBox(0f, 0f, safeW, safeH) }
        }
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.fillMaxWidth().height(h)) {
                panes.forEachIndexed { index, tab ->
                    key(tab) {
                        val box = layout.boxes.getOrElse(index) { PaneBox(0f, 0f, safeW, safeH) }
                        val maximizedHere = maxActive && tab == maximized
                        val targetBox = if (maximizedHere) PaneBox(0f, 0f, safeW, layout.contentHeight) else box
                        val x by animateDpAsState(targetBox.left.dp, moveSpec, label = "窗口横移")
                        val y by animateDpAsState(targetBox.top.dp, moveSpec, label = "窗口纵移")
                        val width by animateDpAsState(targetBox.width.dp, sizeSpec, label = "窗口宽度")
                        val height by animateDpAsState(targetBox.height.dp, sizeSpec, label = "窗口高度")
                        val enter = remember(tab) { Animatable(if (seenTabs.add(tab)) 0f else 1f) }
                        LaunchedEffect(tab) { if (enter.value < 1f) enter.animateTo(1f, deskTween(WorkbenchMotion.ENTER_MILLIS)) }
                        val hiddenByMaximize by animateFloatAsState(
                            targetValue = if (maxActive && !maximizedHere) 0f else if (tab in closing) .55f else 1f,
                            animationSpec = deskTween(200),
                            label = "非最大化窗口淡出",
                        )
                        val moving = dragging == tab
                        val slot = slotByTab[tab] ?: index.coerceIn(0, 7)
                        val layer = layers[slot]
                        val drag = if (panes.size == 1 || maxActive) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(panes, state.stacked, state.splitLeft, layout.left, layout.top) {
                            var tracker: VelocityTracker? = null
                            detectDragGestures(
                                onDragStart = { start ->
                                    cursor = Offset(x.toPx() + start.x, y.toPx() + start.y)
                                    dragging = tab
                                    drop = PaneDrop(index, stacked, state.splitLeft)
                                    tracker = VelocityTracker()
                                },
                                onDragCancel = { dragging = null; drop = PaneDrop(-1); tracker = null },
                                onDragEnd = {
                                    val velocity = tracker?.calculateVelocity()
                                    val speed = if (velocity != null) hypot(velocity.x, velocity.y) / density.density else 0f
                                    fastRelease = speed >= WorkbenchMotion.FAST_RELEASE_DP_PER_SECOND
                                    settling = true
                                    graph.shell.movePane(tab, drop)
                                    dragging = null
                                    drop = PaneDrop(-1)
                                    tracker = null
                                }
                            ) { change, _ ->
                                change.consume()
                                tracker?.addPosition(change.uptimeMillis, change.position)
                                val px = x.toPx() + change.position.x
                                val py = y.toPx() + change.position.y
                                cursor = Offset(px, py)
                                drop = paneDrop(panes.size, px / widthPx, py / heightPx, layout.left / safeW, layout.top / safeH, state.splitLeft)
                            }
                        }
                        Column(Modifier.offset { IntOffset(x.roundToPx(), y.roundToPx()) }.layout { measurable, _ ->
                            // 在测量阶段读取尺寸，避免每帧重组整棵工作台。
                            val child = measurable.measure(Constraints.fixed(width.roundToPx().coerceAtLeast(0), height.roundToPx().coerceAtLeast(0)))
                            layout(child.width, child.height) { child.place(0, 0) }
                        }.zIndex(if (moving) 5f else if (maximizedHere) 4f else 0f).graphicsLayer {
                            val e = enter.value.coerceIn(0f, 1f)
                            val direction = toolEnterDirection(tab)
                            alpha = e * hiddenByMaximize * if (moving) .9f else 1f
                            val scale = when {
                                moving -> .96f
                                maximizedHere -> 1f
                                else -> .98f + .02f * e
                            }
                            scaleX = scale
                            scaleY = scale
                            if (direction == 2) translationY = (1f - e) * WorkbenchMotion.ENTER_OFFSET_DP.dp.toPx()
                            else translationX = (1f - e) * direction * WorkbenchMotion.ENTER_OFFSET_DP.dp.toPx()
                            // 拖动抬起时加投影，落位后阴影归零；只在图形层读帧，不触发布局。
                            shape = RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius)
                            shadowElevation = if (moving) WorkbenchMotion.LIFT_SHADOW_DP.dp.toPx() else 0f
                        }.drawWithContent {
                            // 每帧把窗口当前画面记到固定图层，关闭时直接用最后一帧做非交互退出残影。
                            layer.record { this@drawWithContent.drawContent() }
                            drawLayer(layer)
                        }.deskPanel().then(if (target == index && !moving) Modifier.border(2.dp, palette.accent, RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius)) else Modifier)) {
                            if (tab == WorkbenchTab.CHAT) {
                                ChatPane(graph, mode, Modifier.fillMaxSize(), drag, showMaximize = panes.size > 1)
                            } else if (tab == WorkbenchTab.TERMINAL) {
                                // 终端卡片自带一行标题（⠿ 终端 · Bash · 工作区 ＋ ⋯ ×），PaneGrid 不再叠默认标题行；
                                // 拖拽仍走整窗 drag，由终端把 dragHandle 贴到它自己的标题区。
                                ToolPane(graph, tab, drag = drag, onClose = { graph.shell.closePane(tab) })
                            } else {
                                Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("⠿  " + tab.label, Modifier.weight(1f).then(drag).padding(5.dp), fontSize = DeskType.detail, color = palette.textSecondary)
                                    if (panes.size > 1) {
                                        DeskIconButton(
                                            icon = if (maximizedHere) Icons.Rounded.FullscreenExit else Icons.Rounded.CropSquare,
                                            contentDescription = if (maximizedHere) "还原窗口" else "窗口全屏",
                                            onClick = { graph.shell.toggleMaximized(tab) },
                                            size = 26.dp,
                                        )
                                    }
                                    DeskIconButton(Icons.Rounded.Close, "关闭" + tab.label, { graph.shell.closePane(tab) }, size = 26.dp)
                                }
                                ToolPane(graph, tab)
                            }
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
                // 落位区域预览：跟手显示目标格子的高亮轮廓，抬手后随窗口一起归位。
                val dropPreviewAlpha by animateFloatAsState(
                    targetValue = if (dragging != null && drop.index in panes.indices) 1f else 0f,
                    animationSpec = deskTween(WorkbenchMotion.DROP_PREVIEW_MILLIS),
                    label = "落位预览",
                )
                if (dropPreviewAlpha > 0.01f && drop.index in layout.boxes.indices) {
                    val preview = layout.boxes[drop.index]
                    Box(
                        Modifier
                            .offset { IntOffset(preview.left.dp.roundToPx(), preview.top.dp.roundToPx()) }
                            .layout { measurable, _ ->
                                val child = measurable.measure(Constraints.fixed(preview.width.dp.roundToPx().coerceAtLeast(0), preview.height.dp.roundToPx().coerceAtLeast(0)))
                                layout(child.width, child.height) { child.place(0, 0) }
                            }
                            .zIndex(2f)
                            .graphicsLayer { alpha = dropPreviewAlpha }
                            .background(palette.accent.copy(alpha = 0.10f), RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius))
                            .border(1.5.dp, palette.accent.copy(alpha = 0.72f), RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius))
                            .clearAndSetSemantics { },
                    ) {}
                }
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
                                closing = layout.collapseTargets(panes, divider.axis, raw)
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
                if (dragging != null) Text(dragging!!.label + when {
                    drop.stacked -> if (target == 0) " · 停靠上方" else " · 停靠下方"
                    panes.size == 3 -> if (drop.splitLeft) " · 左侧分栏" else " · 右侧分栏"
                    else -> " · 拖放换位"
                }, color = palette.textPrimary, modifier = Modifier.align(Alignment.TopStart)
                    .offset { IntOffset(cursor.x.toInt() - 42.dp.roundToPx(), cursor.y.toInt() - 18.dp.roundToPx()) }.zIndex(6f)
                    .background(palette.high, RoundedCornerShape(DeskGlassDefaults.ThreadSelectedCornerRadius)).padding(12.dp))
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
