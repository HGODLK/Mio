package com.mio.ui.workbench

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.motion.deskTween
import com.mio.state.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.*

/** 标题栏手势：拖动移窗，双击最大化或还原。坐标统一换算到工作台，窗口跟手移动时不会自激抖动。 */
@Composable
internal fun Modifier.windowTitle(
    root: () -> LayoutCoordinates?,
    onStart: (Offset) -> Unit, onMove: (Offset) -> Unit, onEnd: () -> Unit, onCancel: () -> Unit,
    onDoubleTap: () -> Unit,
): Modifier {
    var title by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    val twice by rememberUpdatedState(onDoubleTap)
    fun global(point: Offset): Offset? {
        val from = title?.takeIf { it.isAttached } ?: return null
        val to = root()?.takeIf { it.isAttached } ?: return null
        return to.localPositionOf(from, point)
    }
    return onGloballyPositioned { title = it }.pointerHoverIcon(PointerIcon.Hand)
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { twice() }) }
        .pointerInput(Unit) {
            detectDragGestures({ point -> global(point)?.let(start) }, { end() }, { cancel() }) { change, _ ->
                change.consume()
                global(change.position)?.let(move)
            }
        }
}

/** 普通工具窗标题行。 */
@Composable
internal fun WindowHeader(graph: AppGraph, tab: WorkbenchTab, title: Modifier) {
    Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("⠿  " + tab.label, Modifier.weight(1f).then(title).padding(5.dp), fontSize = DeskType.detail,
            color = LocalDeskPalette.current.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        WindowButtons(graph, tab)
    }
}

/** 菜单、最大化与关闭；会话窗不可关闭。窄屏只保留关闭。 */
@Composable
internal fun WindowButtons(graph: AppGraph, tab: WorkbenchTab) {
    val state by graph.shell.state.collectAsState()
    if (!state.isPhone) {
        if (state.panes.size > 1) {
            WindowMenu(graph, tab, state)
            val full = state.maximizedPane == tab
            DeskIconButton(if (full) Icons.Rounded.FullscreenExit else Icons.Rounded.CropSquare,
                if (full) "还原窗口" else "最大化窗口", { graph.shell.toggleMaximized(tab) }, size = 26.dp, iconSize = 15.dp)
        }
    }
    if (tab != WorkbenchTab.CHAT) DeskIconButton(Icons.Rounded.Close, "关闭" + tab.label, { graph.shell.closePane(tab) }, size = 26.dp, iconSize = 15.dp)
}

@Composable
private fun WindowMenu(graph: AppGraph, tab: WorkbenchTab, state: ShellUiState) {
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val focus = LocalFocusManager.current
    val shell = graph.shell
    fun act(action: () -> Unit) { open = false; action() }
    Box(BoundsReporter { anchor = it }) {
        DeskIconButton(Icons.Rounded.MoreVert, "窗口菜单", { open = true }, size = 26.dp, iconSize = 15.dp)
    }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(188.dp)) {
        PopupCard {
            if (tab in state.floats) PopupOption("停靠", null, false) { act { shell.dockPane(tab) } }
            else PopupOption("浮动", null, false) { act { shell.floatPane(tab) } }
            PopupOption(if (tab == WorkbenchTab.CHAT) "收起会话" else "最小化", null, false,
                enabled = state.panes.any { it != tab && state.isShown(it) }) {
                act { focus.clearFocus(); shell.minimizePane(tab) }
            }
            if (tab in devicePages) PopupOption("合并到终端与设备", null, false) { act { shell.mergePane(tab) } }
            val page = state.hubContent
            if (tab == WorkbenchTab.TERMINAL && page != WorkbenchTab.TERMINAL)
                PopupOption("将${page.label}拆为独立窗口", null, false) { act { shell.detach(page) } }
            if (tab != WorkbenchTab.CHAT) PopupOption("关闭", null, false) { act { shell.closePane(tab) } }
        }
    }
}

/** 收起与最小化的窗口列表，点按还原。 */
@Composable
internal fun WindowShelf(graph: AppGraph, state: ShellUiState) {
    val hidden = state.panes.filter { !state.isShown(it) }
    var last by remember { mutableStateOf(hidden) }
    if (hidden.isNotEmpty()) last = hidden
    AnimatedVisibility(hidden.isNotEmpty(), enter = expandVertically(deskTween(220)) + fadeIn(deskTween(180)),
        exit = shrinkVertically(deskTween(200)) + fadeOut(deskTween(140))) {
        SlideRow(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp)) {
            for (tab in hidden.ifEmpty { last }) key(tab) {
                WindowChip(if (tab == WorkbenchTab.CHAT) "返回会话" else tab.label, false) { graph.shell.restorePane(tab) }
            }
        }
    }
}

/** 窄屏的窗口切换条：列出已打开的内容。 */
@Composable
internal fun PhoneWindows(graph: AppGraph, state: ShellUiState, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    SlideRow(modifier, scroll) {
        for (tab in state.panes) if (tab != WorkbenchTab.CHAT) key(tab) {
            WindowChip(tab.label, tab == state.activeTab, Modifier.keepVisible(tab == state.activeTab, scroll)) { graph.shell.restorePane(tab) }
        }
    }
}

@Composable
internal fun WindowChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    val background by animateColorAsState(if (selected) palette.selected else palette.high, deskTween(180), label = "窗口标签")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .95f else 1f, deskTween(if (pressed) 80 else 160), label = "窗口标签按压")
    Box(modifier.height(30.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value }.clip(RoundedCornerShape(DeskGlassDefaults.MenuRowCornerRadius)).background(background)
        .clickable(source, LocalIndication.current, onClick = onClick).padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) palette.textPrimary else palette.textSecondary, fontSize = DeskType.detail, maxLines = 1)
    }
}

/** 浮窗四边与四角的缩放命中区；拖动只更新轮廓，松手才提交尺寸。 */
@Composable
internal fun ResizeHandles(box: PaneBox, onStart: () -> Unit, onMove: (Int, Int, Offset) -> Unit, onEnd: () -> Unit, onCancel: () -> Unit) {
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    val corner = 22f
    val edge = 10f
    for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) key(dx, dy) {
        val width = if (dx == 0) box.width - corner else if (dy == 0) edge else corner
        val height = if (dy == 0) box.height - corner else if (dx == 0) edge else corner
        val x = box.left + box.width * (dx + 1) / 2 - width / 2
        val y = box.top + box.height * (dy + 1) / 2 - height / 2
        val icon = when {
            dy == 0 -> android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
            dx == 0 -> android.view.PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW
            dx == dy -> android.view.PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
            else -> android.view.PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW
        }
        Box(Modifier.offset { IntOffset(x.dp.roundToPx(), y.dp.roundToPx()) }.size(width.coerceAtLeast(0f).dp, height.coerceAtLeast(0f).dp)
            .pointerHoverIcon(PointerIcon(icon)).pointerInput(dx, dy) {
                var total = Offset.Zero
                detectDragGestures({ total = Offset.Zero; start() }, { end() }, { cancel() }) { change, amount ->
                    change.consume()
                    total += amount
                    move(dx, dy, total / density)
                }
            })
    }
}

/** 已打开四个窗口时由用户选择：合并、替换或取消。 */
@Composable
internal fun WindowOverflow(graph: AppGraph) {
    val state by graph.shell.state.collectAsState()
    val wanted = state.overflow ?: return
    val palette = LocalDeskPalette.current
    DeskModalDialog({ graph.shell.cancelOverflow() }, Modifier.widthIn(max = 420.dp).fillMaxWidth(.92f)) { close ->
        Text("已打开 4 个窗口", color = palette.textPrimary, fontSize = DeskType.title)
        Text("选择要让出位置的窗口来打开“${wanted.label}”。被替换的窗口可随时重新打开，未保存的草稿、后台任务和连接都会保留。",
            color = palette.textSecondary, fontSize = DeskType.detail)
        Column {
            if (state.canMerge) PopupOption("合并到“终端与设备”", "作为其中一页显示", false) { graph.shell.mergeOverflow() }
            for (tab in state.panes) if (tab != WorkbenchTab.CHAT)
                PopupOption("替换“${tab.label}”", null, false) { graph.shell.replaceWith(tab) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(close) { Text("取消") } }
    }
}
