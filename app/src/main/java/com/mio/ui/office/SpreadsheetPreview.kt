package com.mio.ui.office

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.toSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily

private data class CellSpan(val rowSpan: Int, val colSpan: Int)
private data class Ref(val row: Int, val col: Int)

private fun parseRef(ref: String): Ref? {
    var col = 0
    var index = 0
    while (index < ref.length && ref[index].isLetter()) {
        col = col * 26 + (ref[index].uppercaseChar() - 'A' + 1)
        index++
    }
    val row = ref.substring(index).toIntOrNull() ?: return null
    if (col <= 0 || row <= 0) return null
    return Ref(row - 1, col - 1)
}

private fun parseMerge(ref: String): Pair<Ref, Ref>? {
    val parts = ref.split(':')
    if (parts.size != 2) return null
    val a = parseRef(parts[0]) ?: return null
    val b = parseRef(parts[1]) ?: return null
    return a to b
}

private fun columnName(index: Int): String {
    var value = index + 1
    val out = StringBuilder()
    while (value > 0) {
        val rem = (value - 1) % 26
        out.insert(0, ('A' + rem))
        value = (value - 1) / 26
    }
    return out.toString()
}

/** 表格/工作表网格：列标、行号、真实列宽、合并单元格和按需懒加载行。 */
@Composable
fun SpreadsheetPreview(
    rows: List<List<String>>,
    columnWidths: List<Float>,
    mergedCells: List<String>,
    modifier: Modifier = Modifier,
    headerRow: Boolean = false,
) {
    val palette = LocalDeskPalette.current
    if (rows.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("表格为空", color = palette.textMuted, fontSize = DeskType.detail) }
        return
    }
    val columnCount = maxOf(rows.maxOfOrNull { it.size } ?: 0, 1).coerceAtMost(256)
    val widths = remember(columnWidths, columnCount) {
        List(columnCount) { index ->
            val chars = columnWidths.getOrNull(index) ?: 14f
            (chars * 8.4f + 22f).coerceIn(76f, 360f).dp
        }
    }
    val spans = remember(mergedCells) {
        val map = HashMap<Pair<Int, Int>, CellSpan>()
        mergedCells.forEach { ref ->
            val pair = parseMerge(ref) ?: return@forEach
            val (a, b) = pair
            val rowSpan = b.row - a.row + 1
            val colSpan = b.col - a.col + 1
            if (rowSpan > 0 && colSpan > 0) {
                map[a.row to a.col] = CellSpan(rowSpan, colSpan)
                for (r in a.row..b.row) for (c in a.col..b.col) if (r != a.row || c != a.col) map[r to c] = CellSpan(0, 0)
            }
        }
        map
    }
    val rowHeaderWidth: Dp = 44.dp
    val totalWidth = widths.fold(rowHeaderWidth) { acc, width -> acc + width }
    // 单元格选中状态：点击切换选中/取消，选中框与底色用短时缓动过渡，重选中不重建网格。
    var selected by remember(rows) { mutableStateOf<Pair<Int, Int>?>(null) }
    var origin by remember(rows) { mutableStateOf<Pair<Int,Int>?>(null) }
    val bounds = remember(rows) { mutableMapOf<Pair<Int,Int>, Rect>() }
    val range = selected?.let { CellRange(origin ?: it, it) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun copy() { range?.let { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it.text(rows))) } }
    val selectedRef = selected
    val selectedText by animateColorAsState(if (selectedRef != null) palette.textPrimary else palette.textMuted, deskTween(140), label = "表格选中提示")
    Column(modifier.copyKeys(focus, ::copy)) {
        Row(
            Modifier.fillMaxWidth().height(26.dp).background(palette.low).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                modifier = Modifier.weight(1f),
                text = if (selectedRef != null) {
                    val (row, col) = selectedRef
                    val value = rows.getOrNull(row)?.getOrNull(col).orEmpty().ifBlank { "（空）" }
                    "已选 ${columnName(col)}${row + 1} · $value"
                } else "${rows.size} 行 × $columnCount 列 · 点击查看内容",
                color = selectedText,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (selectedRef != null) Text("复制", color = palette.accent,
                modifier = Modifier.clickable { copy() }.padding(horizontal = 8.dp), fontSize = DeskType.caption)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            Column(Modifier.width(totalWidth).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().height(28.dp).background(palette.low)) {
                    Box(Modifier.width(rowHeaderWidth).fillMaxHeight().border(0.5.dp, palette.subtle))
                    widths.forEachIndexed { index, width ->
                        Box(Modifier.width(width).fillMaxHeight().border(0.5.dp, palette.subtle).background(palette.low), contentAlignment = Alignment.Center) {
                            Text(columnName(index), color = if (selectedRef?.second == index) palette.accent else palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily)
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(rows, key = { index, _ -> index }) { rowIndex, row ->
                        Row(Modifier.fillMaxWidth()) {
                            Box(Modifier.width(rowHeaderWidth).height(34.dp).border(0.5.dp, palette.subtle).background(palette.low), contentAlignment = Alignment.Center) {
                                Text("${rowIndex + 1}", color = if (selectedRef?.first == rowIndex) palette.accent else palette.textMuted, fontSize = DeskType.micro, fontFamily = MonoFamily)
                            }
                            var col = 0
                            while (col < columnCount) {
                                val span = spans[rowIndex to col]
                                if (span != null && span.colSpan == 0) {
                                    col++
                                    continue
                                }
                                val colSpan = (span?.colSpan ?: 1).coerceAtMost(columnCount - col)
                                val width = widths.subList(col, col + colSpan).fold(0.dp) { acc, w -> acc + w }
                                val isHeader = (headerRow && rowIndex == 0) || (rowIndex == 0 && columnWidths.isNotEmpty())
                                val numeric = row.getOrNull(col)?.toDoubleOrNull() != null
                                val cellRef = rowIndex to col
                                DisposableEffect(bounds, cellRef) { onDispose { bounds.remove(cellRef) } }
                                val isSelected = range?.contains(rowIndex, col) == true
                                val baseBackground = if (isHeader) palette.high else if (rowIndex % 2 == 1) palette.low.copy(alpha = 0.42f) else Color.Transparent
                                val cellBackground by animateColorAsState(if (isSelected) palette.accentSoft else baseBackground, deskTween(140), label = "单元格选中背景")
                                val cellEdge by animateColorAsState(if (isSelected) palette.accent else palette.subtle, deskTween(140), label = "单元格选中边框")
                                val cellText by animateColorAsState(if (isSelected) palette.accent else palette.textPrimary, deskTween(140), label = "单元格选中文字")
                                Box(
                                    Modifier.width(width).height(34.dp)
                                        .background(cellBackground)
                                        .border(if (isSelected) 1.5.dp else 0.5.dp, cellEdge)
                                        .onGloballyPositioned { bounds[cellRef] = Rect(it.positionInRoot(), it.size.toSize()) }
                                        .rangeInput(remember(bounds, cellRef) { Any() }, { _, _ ->
                                            focus.requestFocus()
                                            origin = cellRef
                                            selected = cellRef
                                        }, { delta ->
                                            bounds[cellRef]?.let { start ->
                                                bounds.entries.firstOrNull { it.value.contains(start.topLeft + delta) }
                                                    ?.let { selected = it.key }
                                            }
                                        }, { _, _ -> })
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = row.getOrNull(col).orEmpty(),
                                        color = cellText,
                                        fontFamily = if (numeric) MonoFamily else null,
                                        fontSize = DeskType.detail,
                                        fontWeight = if (isHeader || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                col += colSpan
                            }
                        }
                    }
                }
            }
        }
    }
    }
}
