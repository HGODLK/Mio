package com.mio.ui.office

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*

// 鼠标直接拖选，触屏长按后拖选。普通单指滑动和双指缩放仍交给预览层。
internal fun Modifier.rangeInput(key: Any, start: (Offset, Int) -> Unit, move: (Offset) -> Unit,
    end: (Offset, Int) -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val mouse = down.type == PointerType.Mouse
        val pressed = if (mouse) down else awaitLongPressOrCancellation(down.id)
        if (pressed == null) {
            val up = currentEvent.changes.singleOrNull()
            if (up != null && !up.pressed && !up.isConsumed &&
                (up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                start(down.position, 1)
                end(up.position, 1)
            }
            return@awaitEachGesture
        }
        val count = if (mouse) 1 else 2
        var last = down.position
        start(last, count)
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.singleOrNull() ?: break
                change.consume()
                last = change.position
                if (!change.pressed) break
                move(last)
            }
        } finally { end(last, count) }
    }
}

internal fun Modifier.copyKeys(focus: FocusRequester, copy: () -> Unit) =
    focusRequester(focus).onPreviewKeyEvent {
        if (it.isCtrlPressed && it.key == Key.C) {
            if (it.type == KeyEventType.KeyDown) copy()
            true
        } else false
    }.focusable()

@Composable
internal fun Modifier.readSelection(host: OfficeHost): Modifier {
    val kind = host.info?.kind
    if (kind != "spreadsheet" && kind != "text") return this
    val focus = remember { FocusRequester() }
    val count = remember { intArrayOf(1) }
    return copyKeys(focus, host::copySelection).rangeInput(host, { point, clicks ->
        focus.requestFocus()
        count[0] = if (kind == "text") clicks else 1
        host.select("buttondown", point, count[0])
    }, { host.select("move", it, count[0]) }, { point, _ -> host.select("buttonup", point, count[0]) })
}

internal data class CellRange(val first: Pair<Int,Int>, val last: Pair<Int,Int>) {
    val vertical = minOf(first.first, last.first)..maxOf(first.first, last.first)
    val horizontal = minOf(first.second, last.second)..maxOf(first.second, last.second)
    fun contains(row: Int, col: Int) = row in vertical && col in horizontal
    fun text(rows: List<List<String>>) = vertical.joinToString("\n") { r ->
        horizontal.joinToString("\t") { c -> rows.getOrNull(r)?.getOrNull(c).orEmpty() }
    }
}
