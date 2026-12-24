package com.mio.usb

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import kotlinx.coroutines.launch

/** 停在末尾时跟随新内容；向上翻看时保持位置，并可一键回到底部。 */
@Stable
private class FollowState(val list: LazyListState) {
    var follow by mutableStateOf(true)
    private var returning = false

    suspend fun watch() = snapshotFlow { list.isScrollInProgress }.collect { if (!it && !returning) follow = !list.canScrollForward }

    /** 手指滑动或惯性未停时不抢滚动。 */
    suspend fun onContent(last: Int) { if (follow && last >= 0 && !list.isScrollInProgress) list.scrollToItem(last, END) }

    suspend fun toEnd() {
        returning = true
        try {
            val last = list.layoutInfo.totalItemsCount - 1
            if (last < 0) return
            // 离得远时先跳到附近，动画长度保持一致。
            if (last - list.firstVisibleItemIndex > 60) list.scrollToItem(last - 40)
            list.animateScrollToItem(last, END)
            list.scrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0), END)
            follow = true
        } finally { returning = false }
    }

    private companion object { const val END = 100_000 }
}

@Composable
private fun rememberFollow(content: Any?, last: Int): FollowState {
    val list = rememberLazyListState()
    val state = remember(list) { FollowState(list) }
    LaunchedEffect(state) { state.watch() }
    LaunchedEffect(content) { state.onContent(last) }
    return state
}

@Composable
private fun BoxScope.BackToEnd(state: FollowState) {
    val palette = LocalDeskPalette.current
    val scope = rememberCoroutineScope()
    val shown by remember(state) { derivedStateOf { !state.follow && state.list.canScrollForward } }
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomEnd).padding(10.dp),
        enter = fadeIn(deskTween(160)) + scaleIn(deskTween(200), .9f), exit = fadeOut(deskTween(120)) + scaleOut(deskTween(140), .9f)) {
        Text("↓ 回到底部", Modifier.clip(RoundedCornerShape(16.dp)).background(palette.highest).clickable { scope.launch { state.toEnd() } }
            .padding(horizontal = 12.dp, vertical = 8.dp), color = palette.textPrimary, fontSize = DeskType.caption, maxLines = 1)
    }
}

/** 选行时点按切换，平时保留系统的文字选择。 */
@Composable
private fun PickOrSelect(picking: Boolean, content: @Composable () -> Unit) { if (picking) content() else SelectionContainer(content = content) }

@Composable
private fun Modifier.pickLine(link: SerialLink, id: Long): Modifier {
    val picked = link.picked ?: return this
    return fillMaxWidth().background(if (id in picked) LocalDeskPalette.current.accentSoft else Color.Transparent)
        .clickable { link.picked = if (id in picked) picked - id else picked + id }.padding(vertical = 4.dp)
}

@Composable
internal fun SerialTextView(link: SerialLink, lines: List<SerialLine>) {
    val palette = LocalDeskPalette.current
    val shown = remember(lines, link.filter) { if (link.filter.isBlank()) lines else lines.filter { it.flow == SerialFlow.EVENT || it.text.contains(link.filter, true) } }
    val state = rememberFollow(shown, shown.lastIndex)
    if (shown.isEmpty()) return Text(if (lines.isEmpty()) "等待串口输出…" else "没有符合过滤的内容", Modifier.padding(12.dp), color = palette.textMuted, fontSize = DeskType.caption)
    Box(Modifier.fillMaxSize()) {
        PickOrSelect(link.picked != null) {
            LazyColumn(Modifier.fillMaxSize(), state.list, contentPadding = PaddingValues(10.dp)) {
                items(shown, key = { it.id }) { line ->
                    Text(if (link.stamps) line.stamped() else when (line.flow) {
                        SerialFlow.OUT -> "→ " + line.text; SerialFlow.EVENT -> "— " + line.text; SerialFlow.IN -> line.text
                    }, color = when (line.flow) { SerialFlow.OUT -> palette.accent; SerialFlow.EVENT -> palette.textMuted; SerialFlow.IN -> palette.textPrimary },
                        fontFamily = MonoFamily, fontSize = DeskType.caption, modifier = Modifier.pickLine(link, line.id))
                }
            }
        }
        BackToEnd(state)
    }
}

@Composable
internal fun SerialHexView(link: SerialLink, frame: SerialFrame) {
    val palette = LocalDeskPalette.current
    val rows = (frame.hex.size + 15) / 16
    val state = rememberFollow(frame, rows - 1)
    if (rows == 0) return Text("等待串口数据…", Modifier.padding(12.dp), color = palette.textMuted, fontSize = DeskType.caption)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            PickOrSelect(link.picked != null) {
                LazyColumn(Modifier.width(640.dp).fillMaxHeight(), state.list, contentPadding = PaddingValues(10.dp)) {
                    items(rows, key = { frame.offset + it * 16L }) { row ->
                        val start = frame.offset + row * 16L
                        Text(hexRow(start, frame.hex, row * 16, minOf(row * 16 + 16, frame.hex.size)),
                            color = palette.textPrimary, fontFamily = MonoFamily, fontSize = DeskType.caption, maxLines = 1, softWrap = false, modifier = Modifier.pickLine(link, start))
                    }
                }
            }
        }
        BackToEnd(state)
    }
}
