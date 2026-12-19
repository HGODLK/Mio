package com.deskone.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.DeskLayoutMode
import com.deskone.motion.deskTween
import com.deskone.state.*
import com.deskone.theme.*
import com.deskone.ui.chat.ChatPane
import com.deskone.ui.components.*

@Composable
internal fun PaneGrid(graph: AppGraph, mode: DeskLayoutMode) {
    val state by graph.shell.state.collectAsState()
    val panes = state.panes
    val palette = LocalDeskPalette.current
    val density = LocalDensity.current
    var dragging by remember(panes) { mutableStateOf<WorkbenchTab?>(null) }
    var drop by remember(panes) { mutableStateOf(PaneDrop(-1)) }
    var dividerDrag by remember(panes) { mutableStateOf<PaneDividerAxis?>(null) }
    val target = drop.index
    val stacked = panes.size == 2 && state.stacked
    var cursor by remember { mutableStateOf(Offset.Zero) }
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
        // 拖动拖手期间所有窗口位置/尺寸直接跟随指针（snap 无动画），禁止逐帧重启 190ms/220ms 动画；
        // 其它场景（开关窗口、双击复位）仍保留原来的 220ms/190ms 过渡。
        val moveSpec: AnimationSpec<Dp> = if (dividerDrag != null) snap<Dp>() else deskTween(220)
        val sizeSpec: AnimationSpec<Dp> = if (dividerDrag != null) snap<Dp>() else deskTween(190)
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.fillMaxWidth().height(h)) {
                panes.forEachIndexed { index, tab ->
                    key(tab) {
                        val box = layout.boxes.getOrElse(index) { PaneBox(0f, 0f, safeW, safeH) }
                        val x by animateDpAsState(box.left.dp, moveSpec, label = "窗口横移")
                        val y by animateDpAsState(box.top.dp, moveSpec, label = "窗口纵移")
                        val width by animateDpAsState(box.width.dp, sizeSpec, label = "窗口宽度")
                        val height by animateDpAsState(box.height.dp, sizeSpec, label = "窗口高度")
                        val enter = remember { Animatable(if (tab == WorkbenchTab.CHAT) 1f else 0f) }
                        LaunchedEffect(Unit) { enter.animateTo(1f, deskTween(240)) }
                        val moving = dragging == tab
                        val drag = if (panes.size == 1) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(panes, state.stacked, state.splitLeft, layout.left, layout.top) {
                            detectDragGestures(
                                onDragStart = { cursor = Offset(x.toPx() + it.x, y.toPx() + it.y); dragging = tab; drop = PaneDrop(index, stacked, state.splitLeft) },
                                onDragCancel = { dragging = null; drop = PaneDrop(-1) },
                                onDragEnd = {
                                    graph.shell.movePane(tab, drop)
                                    dragging = null
                                    drop = PaneDrop(-1)
                                }
                            ) { change, _ ->
                                change.consume()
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
                        }.zIndex(if (moving) 2f else 0f).graphicsLayer {
                            alpha = enter.value * if (moving) .74f else 1f
                            scaleX = if (moving) .96f else .98f + .02f * enter.value
                            scaleY = scaleX
                            translationY = (1f - enter.value) * 12.dp.toPx()
                        }.deskPanel().then(if (target == index && !moving) Modifier.border(2.dp, palette.accent, RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius)) else Modifier)) {
                            if (tab == WorkbenchTab.CHAT) ChatPane(graph, mode, Modifier.fillMaxSize(), drag)
                            else if (tab == WorkbenchTab.TERMINAL) {
                                // 终端卡片自带一行标题（⠿ 终端 · Bash · 工作区 ＋ ⋯ ×），PaneGrid 不再叠默认标题行；
                                // 拖拽仍走整窗 drag，由终端把 dragHandle 贴到它自己的标题区。
                                ToolPane(graph, tab, drag = drag, onClose = { graph.shell.closePane(tab) })
                            } else {
                                Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("⠿  " + tab.label, Modifier.weight(1f).then(drag).padding(5.dp), fontSize = DeskType.detail, color = palette.textSecondary)
                                    DeskIconButton(Icons.Rounded.Close, "关闭" + tab.label, { graph.shell.closePane(tab) }, size = 26.dp)
                                }
                                ToolPane(graph, tab)
                            }
                        }
                    }
                }
                // 拖手覆盖在窗口间隙上：三窗水平拖手只在分栏侧，四窗拖手避开交叉点（见 layoutPaneGrid）。
                layout.dividers.forEach { divider ->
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
                            onDrag = { ratio ->
                                if (horizontalSplit) graph.shell.previewSplitRatio(ratio) else graph.shell.previewRowRatio(ratio)
                            },
                            onDragEnd = { ratio ->
                                dividerDrag = null
                                if (horizontalSplit) graph.shell.commitSplitRatio(ratio) else graph.shell.commitRowRatio(ratio)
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
                    .offset { IntOffset(cursor.x.toInt() - 42.dp.roundToPx(), cursor.y.toInt() - 18.dp.roundToPx()) }.zIndex(3f)
                    .background(palette.high, RoundedCornerShape(DeskGlassDefaults.ThreadSelectedCornerRadius)).padding(12.dp))
            }
        }
    }
}