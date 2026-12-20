package com.mio.ui.code

import androidx.compose.foundation.layout.size

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import com.mio.AppGraph
import com.mio.core.model.WorkspaceUiState
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton

@Composable
internal fun EditorTabStrip(graph: AppGraph, state: WorkspaceUiState) {
    val palette = LocalDeskPalette.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val list = rememberLazyListState()
    var held by remember(state.projectId) { mutableStateOf<String?>(null) }
    var center by remember { mutableFloatStateOf(0f) }
    fun shift() {
        val path = held ?: return
        val visible = list.layoutInfo.visibleItemsInfo
        val active = visible.find { it.key == path } ?: return
        val target = visible.firstOrNull { center >= it.offset && center < it.offset + it.size } ?: return
        if (target.index != active.index) graph.workspace.moveTab(path, target.index)
    }
    LaunchedEffect(held) {
        if (held == null) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val edge = 36f
            val dx = when {
                center < edge -> -8f
                center > list.layoutInfo.viewportEndOffset - edge -> 8f
                else -> 0f
            }
            if (dx != 0f && list.scrollBy(dx) != 0f) shift()
        }
    }
    LaunchedEffect(state.selectedPath) {
        val index = state.openPaths.indexOf(state.selectedPath)
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none {
                it.index == index && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset
            }) list.animateScrollToItem(index)
    }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        DeskIconButton(Icons.Rounded.Search, "快速打开 · Ctrl P", { graph.shell.setFiles(true) }, size = 28.dp, iconSize = 16.dp)
        if (state.openPaths.isEmpty()) {
            Text("快速打开文件   Ctrl P", Modifier.clickable { graph.shell.setFiles(true) }.padding(horizontal = 6.dp),
                color = palette.textMuted, fontSize = DeskType.caption)
        }
        LazyRow(Modifier.weight(1f), state = list, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(state.openPaths, key = { it }) { path ->
                val selected = state.selectedPath == path
                val color by animateColorAsState(if (selected) palette.high else palette.high.copy(alpha = 0f), if (selected) deskTween(160) else androidx.compose.animation.core.snap(), label = "文件选中")
                val label by animateColorAsState(if (selected) palette.textPrimary else palette.textSecondary, deskTween(140), label = "文件标签文字")
                val dirty = path in state.dirtyPaths
                // 新打开的标签淡入一次；已有标签在切换选中或关闭相邻标签时只做让位。
                Row(Modifier.zIndex(if (held == path) 1f else 0f)
                    .animateItem(fadeInSpec = deskTween(180), placementSpec = if (held == path) null else deskTween(200), fadeOutSpec = null)
                    .graphicsLayer {
                        translationX = if (held == path) list.layoutInfo.visibleItemsInfo.find { it.key == path }
                            ?.let { center - it.offset - it.size / 2f } ?: 0f else 0f
                    }
                    .pointerInput(path, list) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                list.layoutInfo.visibleItemsInfo.find { it.key == path }?.let {
                                    center = it.offset + it.size / 2f
                                    held = path
                                }
                            },
                            onDragCancel = { held = null },
                            onDragEnd = { held = null },
                        ) { change, movement ->
                            change.consume()
                            center += movement.x
                            shift()
                        }
                    }
                    .clip(RoundedCornerShape(9.dp)).background(if (held == path) palette.high else color)
                    .pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource = null, indication = null) { graph.workspace.openFile(path) }
                    .padding(start = 9.dp, end = 2.dp).height(29.dp), verticalAlignment = Alignment.CenterVertically) {
                    val basename = path.substringAfterLast('/')
                    val name = if (state.openPaths.count { it.substringAfterLast('/') == basename } > 1) path else basename
                    com.mio.ui.components.FileSymbol(path, 15.dp)
                    androidx.compose.foundation.layout.Spacer(Modifier.size(5.dp))
                    Text(name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = DeskType.caption, color = label)
                    if (dirty) Text("  ●  ", color = palette.approval, fontSize = DeskType.caption)
                    else DeskIconButton(Icons.Rounded.Close, "关闭 $path", { graph.workspace.closeFile(path) }, size = 24.dp, iconSize = 13.dp)
                }
            }
        }
    }
}
