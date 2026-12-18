package com.deskone.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.theme.DeskType

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullets(val items: List<String>, val ordered: Boolean) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val language: String, val text: String) : MdBlock
    data class Table(val rows: List<List<String>>) : MdBlock
    data object Space : MdBlock
}

/** 轻量 Markdown 渲染器：标题、段落、列表、引用、代码块、表格与行内强调。 */
@Composable
fun MarkdownText(
    source: String,
    modifier: Modifier = Modifier,
    baseColor: Color = LocalDeskPalette.current.textPrimary,
    fontSize: Int = 15,
) {
    val palette = LocalDeskPalette.current
    val blocks = rememberMarkdown(source)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> Text(
                    text = inlineMarkdown(block.text, palette.textEmph, palette.high),
                    color = baseColor,
                    fontSize = when (block.level) { 1 -> DeskType.headline; 2 -> DeskType.title; else -> DeskType.reading },
                    lineHeight = when (block.level) { 1 -> 28.sp; 2 -> 24.sp; else -> 24.sp },
                    fontWeight = FontWeight.SemiBold,
                )
                is MdBlock.Paragraph -> Text(
                    text = inlineMarkdown(block.text, palette.textEmph, palette.high),
                    color = baseColor,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize + 7).sp,
                )
                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.items.forEachIndexed { index, item ->
                        Row {
                            Text(
                                text = if (block.ordered) "${index + 1}." else "•",
                                color = palette.textMuted,
                                fontSize = fontSize.sp,
                                lineHeight = (fontSize + 7).sp,
                                modifier = Modifier.width(24.dp),
                            )
                            Text(
                                text = inlineMarkdown(item, palette.textEmph, palette.high),
                                color = baseColor,
                                fontSize = fontSize.sp,
                                lineHeight = (fontSize + 7).sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                is MdBlock.Quote -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.low)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Box(Modifier.width(3.dp).height(20.dp).background(palette.accent, RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = inlineMarkdown(block.text, palette.textEmph, palette.high),
                        color = palette.textSecondary,
                        fontSize = (fontSize - 1).sp,
                        lineHeight = (fontSize + 5).sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                is MdBlock.Code -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.low),
                ) {
                    if (block.language.isNotBlank()) {
                        Text(
                            text = block.language,
                            color = palette.textMuted,
                            fontSize = DeskType.caption,
                            fontFamily = MonoFamily,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        Text(
                            text = block.text,
                            color = palette.textPrimary,
                            fontFamily = MonoFamily,
                            fontSize = DeskType.detail,
                            lineHeight = 20.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                is MdBlock.Table -> MarkdownTable(block.rows, palette.high, palette.subtle, palette.textPrimary)
                MdBlock.Space -> Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun MarkdownTable(rows: List<List<String>>, header: Color, border: Color, textColor: Color) {
    val columnCount = rows.maxOfOrNull { it.size } ?: 0
    if (columnCount == 0) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, border, RoundedCornerShape(8.dp)),
    ) {
        Column {
            rows.forEachIndexed { rowIndex, row ->
                Row {
                    for (column in 0 until columnCount) {
                        Box(
                            modifier = Modifier
                                .width(148.dp)
                                .background(if (rowIndex == 0) header else Color.Transparent)
                                .border(0.5.dp, border)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = inlineMarkdown(row.getOrNull(column).orEmpty(), LocalDeskPalette.current.textEmph, LocalDeskPalette.current.high),
                                color = textColor,
                                fontSize = DeskType.detail,
                                fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberMarkdown(source: String): List<MdBlock> {
    val key = source
    return androidx.compose.runtime.remember(key) { parseMarkdown(key) }
}

private fun parseMarkdown(source: String): List<MdBlock> {
    val lines = source.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        if (trimmed.isBlank()) {
            if (blocks.lastOrNull() != MdBlock.Space) blocks += MdBlock.Space
            i++; continue
        }
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[i]); i++
            }
            if (i < lines.size) i++
            blocks += MdBlock.Code(lang, code.toString())
            continue
        }
        val heading = Regex("^#{1,6}\\s+(.*)$").find(trimmed)
        if (heading != null) {
            blocks += MdBlock.Heading(trimmed.takeWhile { it == '#' }.length, heading.groupValues[1].trim())
            i++; continue
        }
        if (trimmed.startsWith(">")) {
            val quote = mutableListOf<String>()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                quote += lines[i].trimStart().removePrefix(">").trimStart(); i++
            }
            blocks += MdBlock.Quote(quote.joinToString("\n"))
            continue
        }
        val bullet = Regex("^([-*+]|\\d+[.)])\\s+(.*)$")
        if (bullet.matches(trimmed)) {
            val items = mutableListOf<String>()
            val ordered = trimmed.first().isDigit()
            while (i < lines.size) {
                val match = bullet.matchEntire(lines[i].trimStart()) ?: break
                items += match.groupValues[2]; i++
            }
            blocks += MdBlock.Bullets(items, ordered); continue
        }
        if (looksLikeTableRow(line) && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            val rows = mutableListOf<List<String>>()
            rows += parseTableRow(line)
            i += 2
            while (i < lines.size && looksLikeTableRow(lines[i])) {
                rows += parseTableRow(lines[i]); i++
            }
            blocks += MdBlock.Table(rows); continue
        }
        val paragraph = mutableListOf<String>()
        while (i < lines.size) {
            val current = lines[i]
            val currentTrim = current.trimStart()
            if (currentTrim.isBlank() || currentTrim.startsWith("```") || Regex("^#{1,6}\\s+").containsMatchIn(currentTrim) ||
                currentTrim.startsWith(">") || bullet.matches(currentTrim) || (looksLikeTableRow(current) && i + 1 < lines.size && isTableSeparator(lines[i + 1]))) break
            paragraph += current; i++
        }
        if (paragraph.isNotEmpty()) blocks += MdBlock.Paragraph(paragraph.joinToString("\n"))
    }
    return blocks
}

private fun looksLikeTableRow(line: String): Boolean = line.contains('|') && line.trim().count { it == '|' } >= 1
private fun isTableSeparator(line: String): Boolean = line.trim().trim('|').split('|').all { Regex("^\\s*:?-{3,}:?\\s*$").matches(it) }
private fun parseTableRow(line: String): List<String> = line.trim().trim('|').split('|').map { it.trim() }

fun inlineMarkdown(text: String, codeColor: Color, codeBackground: Color = Color.Unspecified): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(text.substring(i + 2, end)) }
                    i = end + 2
                } else { append(text[i]); i++ }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor, background = codeBackground)) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else { append(text[i]); i++ }
            }
            else -> { append(text[i]); i++ }
        }
    }
}