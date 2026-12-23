package com.mio.ui.git

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.data.workspace.ChangeBlock
import com.mio.data.workspace.ReviewPatch
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.task.TaskAction

/** 审查弹窗与 Git 视图共用的差异正文。 */
@Composable
internal fun ColumnScope.ReviewLines(
    patch: ReviewPatch, split: Boolean, verb: String,
    stage: ((ChangeBlock) -> Unit)?, revert: ((ChangeBlock) -> Unit)?, quote: ((ChangeBlock) -> com.mio.ui.quote.QuotePayload?)? = null,
) {
    val palette = LocalDeskPalette.current
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        // 查看某个版本的完整内容时没有差异块，直接列出全文。
        if (patch.blocks.isEmpty()) items(patch.right.size) { CodeLine(patch.right[it], 0, Modifier.fillMaxWidth()) }
        patch.blocks.forEachIndexed { index, block ->
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(palette.low, RoundedCornerShape(9.dp)),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("  −${block.a + 1}  +${block.b + 1}", Modifier.weight(1f), color = palette.textMuted,
                        fontFamily = MonoFamily, fontSize = DeskType.caption)
                    if (quote != null) com.mio.ui.QuoteHandle("引用") { quote(block) }
                    if (revert != null) TaskAction("撤销到草稿") { revert(block) }
                    if (stage != null) TaskAction(verb + "块") { stage(block) }
                }
            }
            val preceding = minOf(2, block.a - (patch.blocks.getOrNull(index - 1)?.endA ?: 0))
            items(preceding) { i -> CodeLine(patch.left[block.a - preceding + i], 0, Modifier.fillMaxWidth()) }
            val removed = block.endA - block.a
            val added = block.endB - block.b
            if (split) {
                items(maxOf(removed, added)) { i ->
                    Row(Modifier.fillMaxWidth()) {
                        CodeLine(if (i < removed) patch.left[block.a + i] else null, -1, Modifier.weight(1f))
                        CodeLine(if (i < added) patch.right[block.b + i] else null, 1, Modifier.weight(1f))
                    }
                }
            } else {
                items(removed) { CodeLine(patch.left[block.a + it], -1, Modifier.fillMaxWidth()) }
                items(added) { CodeLine(patch.right[block.b + it], 1, Modifier.fillMaxWidth()) }
            }
            if (index == patch.blocks.lastIndex) {
                items(minOf(2, patch.left.size - block.endA)) { CodeLine(patch.left[block.endA + it], 0, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun CodeLine(line: String?, kind: Int, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val bg = when { line == null || kind == 0 -> palette.base; kind > 0 -> palette.diffAddBg; else -> palette.diffDelBg }
    Box(modifier.background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        if (line != null) SelectionContainer {
            val prefix = when (kind) { 1 -> "+ "; -1 -> "− "; else -> "  " }
            Text(prefix + line.trimEnd('\r', '\n') + if (line.endsWith('\n')) "" else "  ↵ 无末尾换行",
                color = palette.textPrimary, fontSize = DeskType.caption, fontFamily = MonoFamily)
        }
    }
}
