package com.deskone.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    private fun plain(inlines: List<MdInline>): String = buildString {
        fun walk(items: List<MdInline>) {
            items.forEach {
                when (it) {
                    is MdInline.Literal -> append(it.text)
                    is MdInline.Code -> append(it.text)
                    is MdInline.Strong -> walk(it.children)
                    is MdInline.Emphasis -> walk(it.children)
                    is MdInline.Strike -> walk(it.children)
                    is MdInline.Link -> walk(it.children)
                    is MdInline.Math -> append(it.formula)
                    is MdInline.Image -> append(it.alt)
                    MdInline.SoftBreak, MdInline.HardBreak -> append('\n')
                }
            }
        }
        walk(inlines)
    }

    @Test fun parsesHeadingsDonotUseRegexFallback() {
        val blocks = MarkdownParser.parse("# 一级\n## 二级\n###### 六级")
        assertEquals(listOf(1, 2, 6), blocks.filterIsInstance<MdBlock.Heading>().map { it.level })
    }

    @Test fun orderedListKeepsStartAndNestedListsStayNested() {
        val blocks = MarkdownParser.parse("3. 第三项\n4. 第四项\n   - 子项 A\n   - 子项 B\n5. 第五项")
        val list = blocks.filterIsInstance<MdBlock.ListBlock>().single()
        assertTrue(list.ordered)
        assertEquals(3, list.start)
        assertEquals(3, list.items.size)
        val nested = list.items.flatMap { it.blocks }.filterIsInstance<MdBlock.ListBlock>().single()
        assertTrue(!nested.ordered)
        assertEquals(2, nested.items.size)
    }

    @Test fun parsesQuoteInlineFormattingLinksCodeStrikeAndEscapes() {
        val blocks = MarkdownParser.parse("> **粗体** *斜体* ~~删除~~ [链接](https://example.com) `code`")
        val quote = blocks.filterIsInstance<MdBlock.Quote>().single()
        val paragraph = quote.blocks.filterIsInstance<MdBlock.Paragraph>().single()
        assertTrue(paragraph.inlines.any { it is MdInline.Strong })
        assertTrue(paragraph.inlines.any { it is MdInline.Emphasis })
        assertTrue(paragraph.inlines.any { it is MdInline.Strike })
        assertTrue(paragraph.inlines.any { it is MdInline.Code })
        assertTrue(paragraph.inlines.any { it is MdInline.Link && it.destination == "https://example.com" })
        val escaped = MarkdownParser.parse("\\*不是斜体\\*").filterIsInstance<MdBlock.Paragraph>().single()
        assertEquals("*不是斜体*", plain(escaped.inlines))
    }

    @Test fun parsesFencedCodeLanguageTableAlignmentTaskListAndRule() {
        val blocks = MarkdownParser.parse("```kotlin\nval x = 1\n```\n\n| 名称 | 数量 | 备注 |\n| :--- | :---: | ---: |\n| 苹果 | 3 | 红 |\n\n- [x] 已完成\n- [ ] 待办\n\n---")
        val code = blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.text)
        val table = blocks.filterIsInstance<MdBlock.Table>().single()
        assertTrue(table.rows[0].header)
        assertEquals(listOf(MdAlign.START, MdAlign.CENTER, MdAlign.END), table.rows[0].cells.map { it.align })
        val list = blocks.filterIsInstance<MdBlock.ListBlock>().single()
        assertEquals(listOf(true, false), list.items.map { it.checked })
        assertTrue(blocks.any { it is MdBlock.Divider })
    }

    @Test fun parsesChinesePathsMathImagesAndRawHtmlAsText() {
        val blocks = MarkdownParser.parse("文件 /root/workspace/高效沟通的艺术.pptx 和 \$E=mc^2\$\n\n![封面](图片/封面.png)\n\n\$\$\n\\\\frac{a}{b}\n\$\$\n\n<script>alert(1)</script>")
        val first = blocks.filterIsInstance<MdBlock.Paragraph>().first()
        assertTrue(plain(first.inlines).contains("/root/workspace/高效沟通的艺术.pptx"))
        assertTrue(first.inlines.any { it is MdInline.Math })
        assertTrue(blocks.any { it is MdBlock.MathBlock })
        val image = MarkdownParser.parse("![封面](图片/封面.png)").filterIsInstance<MdBlock.Paragraph>().single()
        assertTrue(image.inlines.any { it is MdInline.Image && it.destination == "图片/封面.png" })
        assertTrue(blocks.any { it is MdBlock.Html && it.raw.contains("script") })
        assertTrue(blocks.none { it is MdBlock.CodeBlock && it.language == "script" })
    }

    @Test fun unclosedStreamingFenceAndEmphasisDoNotThrow() {
        val blocks = MarkdownParser.parse("前言 **还没闭合\n\n```python\nprint('流式')\n")
        assertTrue(blocks.any { it is MdBlock.CodeBlock && it.language == "python" })
        assertTrue(blocks.filterIsInstance<MdBlock.Paragraph>().isNotEmpty())
    }

    @Test fun longDocumentParsesBoundedWithoutStackOverflowOrException() {
        val source = buildString {
            repeat(1800) { index -> append("## 小节 $index\n\n").append("正文 **加粗** `code_$index` [链接](https://example.com/$index)\n\n") }
            append("```kotlin\n").append("val x = 1\n".repeat(2000)).append("```")
        }
        val blocks = MarkdownParser.parse(source)
        assertTrue(blocks.size > 3000)
        assertTrue(source.length > 100_000)
    }

    @Test fun tableEmptyCellsAndUnicodeSurvive() {
        val table = MarkdownParser.parse("| 列一 | 列二 |\n| --- | --- |\n| 😀 中文 | |").filterIsInstance<MdBlock.Table>().single()
        assertEquals(2, table.rows.size)
        assertEquals("😀 中文", plain(table.rows[1].cells[0].inlines))
        assertEquals("", plain(table.rows[1].cells[1].inlines))
    }
}
