package com.deskone.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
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
    var rowRatio by remember { mutableFloatStateOf(.5f) }
    var dragging by remember(panes) { mutableStateOf<WorkbenchTab?>(null) }
    var drop by remember(panes) { mutableStateOf(PaneDrop(-1)) }
    val target = drop.index
    val stacked = panes.size == 2 && state.stacked
    val hasRows = panes.size >= 3 || stacked
    var cursor by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
        val gap = 8.dp
        val w = maxWidth
        val h = if (hasRows) maxOf(maxHeight, 568.dp) else maxHeight
        val left = ((w - gap) * state.splitRatio).coerceIn(332.dp, maxOf(332.dp, w - gap - 332.dp))
        val top = if (!hasRows) h else ((h - gap) * rowRatio).coerceIn(280.dp, h - gap - 280.dp)
        val widthPx = with(density) { w.toPx() }
        val heightPx = with(density) { h.toPx() }
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.fillMaxWidth().height(h)) {
                panes.forEachIndexed { index, tab -> key(tab) {
                    val right = if (panes.size == 3) (index != 0) != state.splitLeft else !stacked && index % 2 == 1
                    val below = index >= 2 || stacked && index == 1
                    val split = stacked || panes.size == 4 || panes.size == 3 && index != 0
                    val x by animateDpAsState(if (right) left + gap else 0.dp, deskTween(220), label = "窗口横移")
                    val y by animateDpAsState(if (below) top + gap else 0.dp, deskTween(220), label = "窗口纵移")
                    val width by animateDpAsState(if (panes.size == 1 || stacked) w else if (right) w-left-gap else left, deskTween(190), label = "窗口宽度")
                    val height by animateDpAsState(if (!split) h else if (below) h-top-gap else top, deskTween(190), label = "窗口高度")
                    val enter = remember { Animatable(if (tab == WorkbenchTab.CHAT) 1f else 0f) }
                    LaunchedEffect(Unit) { enter.animateTo(1f, deskTween(240)) }
                    val moving = dragging == tab
                    val drag = if (panes.size == 1) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(panes, left, top, stacked, state.splitLeft) {
                        detectDragGestures(
                            onDragStart = { cursor = Offset(x.toPx()+it.x,y.toPx()+it.y); dragging = tab; drop = PaneDrop(index, stacked, state.splitLeft) },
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
                            cursor = Offset(px,py)
                            drop = paneDrop(panes.size, px / widthPx, py / heightPx, left.toPx() / widthPx,
                                top.toPx() / heightPx, state.splitLeft)
                        }
                    }
                    Column(Modifier.offset { IntOffset(x.roundToPx(), y.roundToPx()) }.size(width,height).zIndex(if (moving) 2f else 0f).graphicsLayer {
                        alpha = enter.value * if (moving) .74f else 1f
                        scaleX = if (moving) .96f else .98f + .02f * enter.value
                        scaleY = scaleX
                        translationY = (1f - enter.value) * 12.dp.toPx()
                    }.deskPanel().then(if (target == index && !moving) Modifier.border(2.dp,palette.accent,RoundedCornerShape(18.dp)) else Modifier)) {
                        if (tab == WorkbenchTab.CHAT) ChatPane(graph,mode,Modifier.fillMaxSize(), drag)
                        else {
                            Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("⠿  " + tab.label, Modifier.weight(1f).then(drag).padding(5.dp), fontSize = DeskType.detail, color = palette.textSecondary)
                                DeskIconButton(Icons.Rounded.Close, "关闭" + tab.label, { graph.shell.closePane(tab) }, size = 26.dp)
                            }
                            ToolPane(graph,tab)
                        }
                    }
                } }
                if (panes.size >= 2 && !stacked) Box(Modifier.offset { IntOffset(left.roundToPx(), 0) }.width(gap).fillMaxHeight()
                    .pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW))
                    .draggable(rememberDraggableState { graph.shell.setSplitRatio(graph.shell.state.value.splitRatio + it / widthPx) }, Orientation.Horizontal))
                if (hasRows) Box(Modifier.offset { IntOffset(if (panes.size == 3 && !state.splitLeft) (left+gap).roundToPx() else 0, top.roundToPx()) }
                    .width(if (panes.size != 3) w else if (state.splitLeft) left else w-left-gap).height(gap)
                    .pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW))
                    .draggable(rememberDraggableState { rowRatio = (rowRatio + it / heightPx).coerceIn(.2f,.8f) }, Orientation.Vertical))
                if (dragging != null) Text(dragging!!.label + when {
                    drop.stacked -> if (target == 0) " · 停靠上方" else " · 停靠下方"
                    panes.size == 3 -> if (drop.splitLeft) " · 左侧分栏" else " · 右侧分栏"
                    else -> " · 拖放换位"
                }, color = palette.textPrimary, modifier = Modifier.align(Alignment.TopStart)
                    .offset { IntOffset(cursor.x.toInt() - 42.dp.roundToPx(),cursor.y.toInt() - 18.dp.roundToPx()) }.zIndex(3f)
                    .background(palette.high,RoundedCornerShape(12.dp)).padding(12.dp))
            }
        }
    }
}
