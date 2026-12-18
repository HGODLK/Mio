package com.deskone.ui.components

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

internal enum class MdAlign { START, CENTER, END }

internal sealed interface MdInline {
    data class Literal(val text: String) : MdInline
    data class Strong(val children: List<MdInline>) : MdInline
    data class Emphasis(val children: List<MdInline>) : MdInline
    data class Strike(val children: List<MdInline>) : MdInline
    data class Code(val text: String) : MdInline
    data class Link(val destination: String, val children: List<MdInline>) : MdInline
    data class Image(val destination: String, val alt: String) : MdInline
    data class Math(val formula: String) : MdInline
    data object SoftBreak : MdInline
    data object HardBreak : MdInline
}

internal data class MdTableCell(val inlines: List<MdInline>, val align: MdAlign)
internal data class MdTableRow(val cells: List<MdTableCell>, val header: Boolean)
internal data class MdListItem(val blocks: List<MdBlock>, val checked: Boolean?)

internal sealed interface MdBlock {
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock
    data class Paragraph(val inlines: List<MdInline>) : MdBlock
    data class CodeBlock(val language: String, val text: String) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<MdListItem>) : MdBlock
    data class Table(val rows: List<MdTableRow>) : MdBlock
    data class MathBlock(val formula: String) : MdBlock
    data class Html(val raw: String) : MdBlock
    data object Divider : MdBlock
}

/**
 * CommonMark Java 解析后转成不可变块模型。正文、引用、列表的真实嵌套与有序列表起始号
 * 都由标准解析器处理，不再靠逐条正则叠补丁。
 */
internal object MarkdownParser {
    private val parser: Parser = Parser.builder()
        .extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                TaskListItemsExtension.create(),
                AutolinkExtension.create(),
            ),
        )
        .build()

    fun parse(source: String): List<MdBlock> = parseBlocks(parser.parse(source))

    private fun parseBlocks(parent: Node): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        var child = parent.firstChild
        while (child != null) {
            when (child) {
                is Heading -> out += MdBlock.Heading(child.level.coerceIn(1, 6), parseInlines(child))
                is Paragraph -> {
                    val inlines = parseInlines(child)
                    val plain = inlines.joinToString("") {
                        when (it) {
                            is MdInline.Literal -> it.text
                            MdInline.SoftBreak, MdInline.HardBreak -> "\n"
                            else -> ""
                        }
                    }.trim()
                    val formula = if (plain.startsWith("$$") && plain.endsWith("$$") && plain.length > 4) {
                        plain.removePrefix("$$").removeSuffix("$$").trim()
                    } else null
                    if (!formula.isNullOrBlank() && inlines.none { it is MdInline.Image || it is MdInline.Math }) {
                        out += MdBlock.MathBlock(formula)
                    } else if (inlines.any { it !is MdInline.SoftBreak }) {
                        out += MdBlock.Paragraph(inlines)
                    }
                }
                is FencedCodeBlock -> out += MdBlock.CodeBlock(
                    child.info.orEmpty().trim().substringBefore(' ').substringBefore('{'),
                    child.literal.orEmpty().trimEnd('\n'),
                )
                is IndentedCodeBlock -> out += MdBlock.CodeBlock("", child.literal.orEmpty().trimEnd('\n'))
                is BlockQuote -> out += MdBlock.Quote(parseBlocks(child))
                is BulletList -> out += parseList(child, ordered = false, start = 1)
                is OrderedList -> out += parseList(child, ordered = true, start = child.markerStartNumber ?: 1)
                is ThematicBreak -> out += MdBlock.Divider
                is TableBlock -> out += MdBlock.Table(parseTable(child))
                is HtmlBlock -> out += MdBlock.Html(child.literal.orEmpty().trimEnd('\n'))
                is LinkReferenceDefinition -> Unit
                is ListItem -> parseBlocks(child).forEach { out += it }
                else -> {
                    // 扩展节点未识别时只继续读其子块，不执行或丢弃其后的正文。
                    val nested = parseBlocks(child)
                    if (nested.isNotEmpty()) out += nested else child.next?.let { }
                }
            }
            child = child.next
        }
        return out
    }

    private fun parseList(list: Node, ordered: Boolean, start: Int): MdBlock.ListBlock {
        val items = ArrayList<MdListItem>()
        var child = list.firstChild
        while (child != null) {
            if (child is ListItem) {
                var checked: Boolean? = null
                var marker = child.firstChild
                while (marker != null) {
                    if (marker is TaskListItemMarker) checked = marker.isChecked()
                    marker = marker.next
                }
                val blocks = ArrayList<MdBlock>()
                var itemChild = child.firstChild
                while (itemChild != null) {
                    val before = blocks.size
                    if (itemChild !is TaskListItemMarker) {
                        // 复用块解析：临时包一层会破坏源节点，因此逐个直接转换同级节点。
                        when (itemChild) {
                            is Paragraph -> {
                                val inlines = parseInlines(itemChild)
                                if (inlines.any { it !is MdInline.SoftBreak }) blocks += MdBlock.Paragraph(inlines)
                            }
                            is BulletList -> blocks += parseList(itemChild, false, 1)
                            is OrderedList -> blocks += parseList(itemChild, true, itemChild.markerStartNumber ?: 1)
                            is FencedCodeBlock -> blocks += MdBlock.CodeBlock(
                                itemChild.info.orEmpty().trim().substringBefore(' '), itemChild.literal.orEmpty().trimEnd('\n'),
                            )
                            is IndentedCodeBlock -> blocks += MdBlock.CodeBlock("", itemChild.literal.orEmpty().trimEnd('\n'))
                            is BlockQuote -> blocks += MdBlock.Quote(parseBlocks(itemChild))
                            is TableBlock -> blocks += MdBlock.Table(parseTable(itemChild))
                            is Heading -> blocks += MdBlock.Heading(itemChild.level.coerceIn(1, 6), parseInlines(itemChild))
                            is HtmlBlock -> blocks += MdBlock.Html(itemChild.literal.orEmpty().trimEnd('\n'))
                            else -> if (parseBlocks(itemChild).size > before) blocks += parseBlocks(itemChild)
                        }
                    }
                    itemChild = itemChild.next
                }
                items += MdListItem(blocks, checked)
            }
            child = child.next
        }
        return MdBlock.ListBlock(ordered, start, items)
    }

    private fun parseTable(table: Node): List<MdTableRow> {
        val rows = ArrayList<MdTableRow>()
        fun visit(node: Node) {
            if (node is TableRow) {
                val cells = ArrayList<MdTableCell>()
                var header = false
                var cell = node.firstChild
                while (cell != null) {
                    if (cell is TableCell) {
                        header = header || cell.isHeader
                        val align = when (cell.alignment) {
                            TableCell.Alignment.CENTER -> MdAlign.CENTER
                            TableCell.Alignment.RIGHT -> MdAlign.END
                            else -> MdAlign.START
                        }
                        cells += MdTableCell(parseInlines(cell), align)
                    }
                    cell = cell.next
                }
                if (cells.isNotEmpty()) rows += MdTableRow(cells, header)
                return
            }
            var child = node.firstChild
            while (child != null) {
                visit(child)
                child = child.next
            }
        }
        visit(table)
        return rows
    }

    private fun parseInlines(parent: Node): List<MdInline> {
        val out = ArrayList<MdInline>()
        var child = parent.firstChild
        while (child != null) {
            when (child) {
                is Text -> out += splitMath(child.literal.orEmpty())
                is Code -> out += MdInline.Code(child.literal.orEmpty())
                is Emphasis -> out += MdInline.Emphasis(parseInlines(child))
                is StrongEmphasis -> out += MdInline.Strong(parseInlines(child))
                is Strikethrough -> out += MdInline.Strike(parseInlines(child))
                is Link -> out += MdInline.Link(child.destination.orEmpty(), parseInlines(child))
                is Image -> out += MdInline.Image(child.destination.orEmpty(), plainText(child))
                is SoftLineBreak -> out += MdInline.SoftBreak
                is HardLineBreak -> out += MdInline.HardBreak
                is HtmlInline -> out += MdInline.Literal(child.literal.orEmpty())
                is TaskListItemMarker -> Unit
                else -> {
                    val nested = parseInlines(child)
                    if (nested.isNotEmpty()) out += nested else if (child is Node) Unit
                }
            }
            child = child.next
        }
        return out
    }

    private fun splitMath(text: String): List<MdInline> {
        if ('$' !in text) return listOf(MdInline.Literal(text))
        val out = ArrayList<MdInline>()
        var index = 0
        var plainStart = 0
        while (index < text.length) {
            if (text[index] != '$' || (index > 0 && text[index - 1] == '\\') || (index + 1 < text.length && text[index + 1] == '$')) {
                index++
                continue
            }
            var end = index + 1
            while (end < text.length && (text[end] != '$' || text[end - 1] == '\\' || (end + 1 < text.length && text[end + 1] == '$'))) end++
            if (end < text.length && text[end] == '$' && end > index + 1 && !text.substring(index + 1, end).contains('\n')) {
                if (index > plainStart) out += MdInline.Literal(text.substring(plainStart, index))
                out += MdInline.Math(text.substring(index + 1, end))
                index = end + 1
                plainStart = index
            } else {
                index++
            }
        }
        if (plainStart < text.length) out += MdInline.Literal(text.substring(plainStart))
        return out
    }

    private fun plainText(node: Node): String = buildString {
        var child = node.firstChild
        fun walk(n: Node) {
            var c = n.firstChild
            while (c != null) {
                when (c) {
                    is Text -> append(c.literal.orEmpty())
                    is Code -> append(c.literal.orEmpty())
                    else -> walk(c)
                }
                c = c.next
            }
        }
        walk(node)
    }
}
