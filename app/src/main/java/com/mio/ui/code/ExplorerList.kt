package com.mio.ui.code

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.mio.motion.deskTween
import kotlinx.coroutines.delay

/** 退出行暂留原位，直到高度收拢。保留相同路径的组合，连续反向操作从当前进度继续。 */
internal fun mergeTreeRows(old: List<ExplorerRow>, next: List<ExplorerRow>, visible: Set<Any>): List<ExplorerRow> {
    val target = next.mapTo(hashSetOf()) { it.path }
    val leaving = mutableMapOf<String?, MutableList<ExplorerRow>>()
    var previous: String? = null
    for (row in old) {
        if (row.path in target) previous = row.path
        else if (row.path in visible) leaving.getOrPut(previous) { mutableListOf() }.add(row)
    }
    if (leaving.isEmpty()) return next
    return buildList {
        addAll(leaving[null].orEmpty())
        for (row in next) {
            add(row)
            addAll(leaving[row.path].orEmpty())
        }
    }
}

@Composable
internal fun ExplorerList(
    rows: List<ExplorerRow>,
    open: Set<String>,
    cursor: String?,
    modifier: Modifier,
    list: LazyListState = rememberLazyListState(),
    status: Map<String, String> = emptyMap(),
    dirty: Set<String> = emptySet(),
    picked: List<String>? = null,
    quote: (ExplorerRow) -> com.mio.ui.quote.QuotePayload? = { null },
    menu: (ExplorerRow, Rect) -> Unit = { _, _ -> },
    activate: (ExplorerRow) -> Unit,
) {
    var shown by remember { mutableStateOf(rows) }
    var arriving by remember { mutableStateOf(emptySet<String>()) }
    val paths = remember(rows) { rows.mapTo(hashSetOf()) { it.path } }
    LaunchedEffect(rows) {
        if (shown == rows && arriving.isEmpty()) return@LaunchedEffect
        // 首次异步填充和重新挂载直接呈现，不把整棵树当成新展开的子目录。
        if (shown.isEmpty()) {
            shown = rows
            arriving = emptySet()
            return@LaunchedEffect
        }
        val visible = list.layoutInfo.visibleItemsInfo.mapTo(hashSetOf()) { it.key }
        val previous = shown.mapTo(hashSetOf()) { it.path }
        // 大目录只对首屏新增项做入场，避免零高度行令整棵树一次性进入组合。
        arriving = rows.asSequence().map { it.path }.filterNot { it in previous }.take(36).toSet()
        shown = mergeTreeRows(shown, rows, visible)
        delay(320)
        shown = rows
        arriving = emptySet()
    }
    LazyColumn(modifier, state = list) {
        items(shown, key = { it.path }, contentType = { it.folder }) { row ->
            val present = row.path in paths
            val transition = remember(row.path) { MutableTransitionState(row.path !in arriving) }
            transition.targetState = present
            AnimatedVisibility(
                visibleState = transition,
                enter = expandVertically(deskTween(240), expandFrom = Alignment.Top) +
                    slideInVertically(deskTween(320)) { -it / 8 } + fadeIn(deskTween(240)),
                exit = shrinkVertically(deskTween(240), shrinkTowards = Alignment.Top) +
                    slideOutVertically(deskTween(240)) { -it / 8 } + fadeOut(deskTween(160)),
            ) {
                ExplorerItem(row, if (picked != null) row.path in picked else row.path == cursor, row.path in open, status[row.path], row.path in dirty,
                    { if (present) activate(row) }, { if (present) menu(row, it) }, quote = { quote(row) })
            }
        }
    }
}
