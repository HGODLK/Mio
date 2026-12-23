package com.mio.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.motion.deskTween
import com.mio.state.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.FileSymbol
import com.mio.ui.quote.QuoteDelivery
import com.mio.ui.quote.QuoteGate
import com.mio.ui.quote.QuotePayload
import kotlinx.coroutines.delay

/** 输入框作为落点：[locate] 更新并返回插入位置，[insert] 写入草稿。 */
internal class QuoteTarget(val locate: (Offset?) -> Int?, val insert: (List<String>, Int?) -> Unit) { var bounds = Rect.Zero }

internal class QuoteDrag {
    var payload by mutableStateOf<QuotePayload?>(null)
    var cursor by mutableStateOf(Offset.Zero)
    var start = Offset.Zero
    var down = Offset.Zero
    var pointer = PointerId(0)
    var menu: () -> Unit = {}
    var target by mutableStateOf<QuoteTarget?>(null)
    /** 会话被收起或遮住时显示的接收区。 */
    var zone = Rect.Zero
    var delivery by mutableStateOf<QuoteDelivery?>(null)

    /** 菜单与点按入口：等价于放到光标处。 */
    fun send(payload: QuotePayload?) { if (payload != null && payload.items.isNotEmpty()) delivery = QuoteDelivery(payload, null) }

    fun begin(payload: QuotePayload, change: PointerInputChange, from: Offset, at: Offset, menu: () -> Unit = {}) {
        this.payload = payload; pointer = change.id; start = from; down = at; cursor = at; this.menu = menu
    }
}

internal val LocalQuoteDrag = staticCompositionLocalOf<QuoteDrag?> { null }

private fun ShellUiState.chatShown() = if (isPhone) !toolVisible else isShown(WorkbenchTab.CHAT)

/** 拖动由最外层统一跟踪：展开会话时来源窗口即使离开画面，手势也不会中断。 */
@Composable
internal fun FileDragHost(graph: AppGraph, content: @Composable () -> Unit) {
    val drag = remember { QuoteDrag() }
    val shell by graph.shell.state.collectAsState()
    var origin by remember { mutableStateOf(Offset.Zero) }
    var before by remember { mutableStateOf<ShellUiState?>(null) }

    fun finish(cancelled: Boolean, slop: Float) {
        val payload = drag.payload ?: return
        val target = drag.target.takeIf { shell.chatShown() }
        val inside = target != null && target.bounds.contains(drag.cursor)
        val zone = !shell.chatShown() && drag.zone.contains(drag.cursor)
        val at = if (inside) target!!.locate(drag.cursor) else null
        target?.locate(null)
        drag.payload = null
        if (!cancelled && (inside || zone)) { before = null; drag.delivery = QuoteDelivery(payload, at) }
        else {
            // 没有放下时恢复拖动前的窗口。
            before?.let { old -> graph.shell.edit(persist = false) { it.copy(toolHidden = old.toolHidden, chatCollapsed = old.chatCollapsed, maximizedPane = old.maximizedPane, order = old.order, activeTab = old.activeTab) } }
            before = null
            if (!cancelled && (drag.cursor - drag.down).getDistance() < slop) drag.menu()
        }
    }

    CompositionLocalProvider(LocalQuoteDrag provides drag) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }.pointerInput(drag) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (drag.payload == null) continue
                    val change = event.changes.firstOrNull { it.id == drag.pointer } ?: continue
                    if (change.pressed) {
                        drag.cursor = origin + change.position
                        drag.target?.let { target -> target.locate(drag.cursor.takeIf { shell.chatShown() && target.bounds.contains(it) }) }
                    } else finish(cancelled = change.isConsumed, viewConfiguration.touchSlop)
                    change.consume()
                }
            }
        }) {
            content()
            ChatZone(drag, visible = drag.payload != null && !shell.chatShown()) {
                before = shell
                graph.shell.revealChat()
            }
            drag.payload?.let { payload ->
                val progress = remember(payload) { Animatable(0f) }
                LaunchedEffect(payload) { progress.animateTo(1f, deskTween(150)) }
                val palette = LocalDeskPalette.current
                Row(Modifier.graphicsLayer {
                    val pos = drag.start + (drag.cursor - drag.start) * progress.value - origin
                    translationX = pos.x - 16.dp.toPx()
                    translationY = pos.y - size.height - 6.dp.toPx() * progress.value
                    scaleX = .7f + .3f * progress.value
                    scaleY = scaleX
                    alpha = .95f
                }.widthIn(max = 260.dp).clip(RoundedCornerShape(10.dp)).background(palette.high).padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FileSymbol(payload.icon, 18.dp, payload.folder)
                    Text(payload.label, color = palette.textPrimary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        QuoteGate(graph, drag)
    }
}

@Composable
private fun BoxScope.ChatZone(drag: QuoteDrag, visible: Boolean, reveal: () -> Unit) {
    val palette = LocalDeskPalette.current
    val inside by remember(drag) { derivedStateOf { drag.payload != null && drag.zone.contains(drag.cursor) } }
    val open by rememberUpdatedState(reveal)
    LaunchedEffect(inside, visible) { if (inside && visible) { delay(350); open() } }
    AnimatedVisibility(visible, Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
        enter = slideInVertically(deskTween(220)) { it } + fadeIn(deskTween(180)), exit = slideOutVertically(deskTween(180)) { it / 2 } + fadeOut(deskTween(140))) {
        val tint by animateColorAsState(if (inside) palette.accentSoft else palette.high, deskTween(140), label = "接收区")
        Box(Modifier.onGloballyPositioned { drag.zone = it.boundsInWindow() }.widthIn(min = 260.dp).clip(RoundedCornerShape(18.dp)).background(tint)
            .padding(horizontal = 26.dp, vertical = 18.dp), contentAlignment = Alignment.Center) {
            Text(if (inside) "正在展开会话…" else "拖到这里引用到对话", color = palette.accent, fontSize = DeskType.body)
        }
    }
    DisposableEffect(visible) { onDispose { drag.zone = Rect.Zero } }
}

internal fun Modifier.fileDrop(enabled: Boolean, locate: (Offset?) -> Int?, insert: (List<String>, Int?) -> Unit): Modifier = composed {
    val drag = LocalQuoteDrag.current ?: return@composed this
    if (!enabled) return@composed this
    val find by rememberUpdatedState(locate)
    val put by rememberUpdatedState(insert)
    val target = remember { QuoteTarget({ find(it) }, { tokens, at -> put(tokens, at) }) }
    DisposableEffect(drag, target) {
        drag.target = target
        onDispose { if (drag.target === target) drag.target = null }
    }
    onGloballyPositioned { target.bounds = it.boundsInWindow() }
}

/** 长按拖出引用；长按后没有移动则打开菜单。 */
internal fun Modifier.fileDrag(key: Any?, iconX: Int, payload: () -> QuotePayload?, menu: () -> Unit = {}): Modifier = composed {
    val drag = LocalQuoteDrag.current ?: return@composed this
    val haptic = LocalHapticFeedback.current
    val show by rememberUpdatedState(menu)
    val make by rememberUpdatedState(payload)
    val bounds = remember { mutableStateOf(Rect.Zero) }
    onGloballyPositioned { bounds.value = it.boundsInWindow() }.pointerInput(drag, key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            val item = make() ?: return@awaitEachGesture show()
            held.consume()
            drag.begin(item, held, Offset(bounds.value.left + iconX.dp.toPx(), bounds.value.center.y), bounds.value.topLeft + held.position) { show() }
            waitForUpOrCancellation()
        }
    }
}

/** 选区旁的引用手柄：点按放到光标处，按住拖动可选择落点。 */
@Composable
internal fun QuoteHandle(label: String, modifier: Modifier = Modifier, payload: () -> QuotePayload?) {
    val drag = LocalQuoteDrag.current ?: return
    val palette = LocalDeskPalette.current
    val make by rememberUpdatedState(payload)
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Text("⠿ $label", modifier.onGloballyPositioned { bounds = it.boundsInWindow() }.clip(RoundedCornerShape(9.dp)).background(palette.accentSoft)
        .pointerInput(drag) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val moved = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                make()?.let { drag.begin(it, moved, bounds.center, bounds.topLeft + moved.position) }
            }
        }.clickable { drag.send(make()) }.heightIn(min = 32.dp).padding(horizontal = 10.dp, vertical = 7.dp),
        color = palette.accent, fontSize = DeskType.caption, maxLines = 1)
}
