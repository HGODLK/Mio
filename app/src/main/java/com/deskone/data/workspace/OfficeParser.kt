package com.deskone.data.workspace

import com.deskone.core.model.DocxBlock
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.SheetPreview
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.util.zip.ZipFile

/** 端内 Office 轻量解析器：Markdown、CSV、XLSX、DOCX，不依赖远程服务。 */
object OfficeParser {
    fun parse(file: File): OfficeDocument = when (file.extension.lowercase()) {
        "md", "markdown", "txt" -> OfficeDocument.Markdown(file.readText())
        "csv" -> OfficeDocument.Csv(parseCsv(file.readText()))
        "xlsx" -> OfficeDocument.Spreadsheet(parseXlsx(file))
        "docx" -> OfficeDocument.Docx(parseDocx(file))
        else -> OfficeDocument.Unsupported(file.name, "该文件类型暂不支持端内预览")
    }

    fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"'); i++
                    } else quoted = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                ',' -> { row += cell.toString(); cell.clear() }
                '\n' -> { row += cell.toString().trimEnd('\r'); cell.clear(); rows += row; row = mutableListOf() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString().trimEnd('\r')
            rows += row
        }
        return rows.filter { it.any { cellValue -> cellValue.isNotBlank() } }
    }

    private fun parseXlsx(file: File): List<SheetPreview> = ZipFile(file).use { zip ->
        val shared = zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
            val items = mutableListOf<String>()
            val parser = parser()
            parser.setInput(zip.getInputStream(entry), "UTF-8")
            val current = StringBuilder()
            var inItem = false
            var inText = false
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                val event = parser.next()
                val local = parser.name.orEmpty().substringAfter(':')
                when (event) {
                    XmlPullParser.START_TAG -> when (local) {
                        "si" -> { inItem = true; current.clear() }
                        "t" -> if (inItem) inText = true
                    }
                    XmlPullParser.TEXT -> if (inItem && inText) current.append(parser.text.orEmpty())
                    XmlPullParser.END_TAG -> when (local) {
                        "t" -> inText = false
                        "si" -> { items += current.toString(); inItem = false }
                    }
                }
            }
            items
        }.orEmpty()

        val sheetEntries = zip.entries().asSequence()
            .filter { it.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
            .sortedBy { it.name }
            .toList()
        val names = parseWorkbookSheetNames(zip)
        sheetEntries.mapIndexed { index, entry ->
            SheetPreview(names.getOrNull(index) ?: "Sheet${index + 1}", parseSheet(zip.getInputStream(entry), shared))
        }.ifEmpty { listOf(SheetPreview("空工作簿", emptyList())) }
    }

    private fun parseWorkbookSheetNames(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/workbook.xml") ?: return emptyList()
        val parser = parser()
        parser.setInput(zip.getInputStream(entry), "UTF-8")
        val names = mutableListOf<String>()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.next() == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfter(':') == "sheet") {
                names += parser.getAttributeValue(null, "name").orEmpty()
            }
        }
        return names.filter { it.isNotBlank() }
    }

    private fun parseSheet(input: java.io.InputStream, shared: List<String>): List<List<String>> {
        val rows = mutableListOf<MutableList<String>>()
        val parser = parser()
        parser.setInput(input, "UTF-8")
        var currentRow = mutableListOf<String>()
        var cellCol = 0
        var cellType = ""
        var value = StringBuilder()
        var inline = StringBuilder()
        var inValue = false
        var inInlineText = false
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            val event = parser.next()
            val local = parser.name.orEmpty().substringAfter(':')
            when (event) {
                XmlPullParser.START_TAG -> when (local) {
                    "row" -> currentRow = mutableListOf()
                    "c" -> {
                        cellType = parser.getAttributeValue(null, "t").orEmpty()
                        cellCol = columnIndex(parser.getAttributeValue(null, "r").orEmpty())
                        value.clear(); inline.clear()
                    }
                    "v" -> inValue = true
                    "t" -> if (cellType == "inlineStr") inInlineText = true
                }
                XmlPullParser.TEXT -> {
                    if (inValue) value.append(parser.text.orEmpty())
                    if (inInlineText) inline.append(parser.text.orEmpty())
                }
                XmlPullParser.END_TAG -> when (local) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> {
                        val raw = value.toString()
                        val text = when (cellType) {
                            "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                            "inlineStr" -> inline.toString()
                            "b" -> if (raw == "1") "TRUE" else "FALSE"
                            else -> raw
                        }
                        while (currentRow.size <= cellCol) currentRow += ""
                        currentRow[cellCol] = text
                    }
                    "row" -> if (currentRow.any { it.isNotBlank() }) rows += currentRow
                }
            }
        }
        return rows
    }

    private fun columnIndex(ref: String): Int {
        var result = 0
        for (ch in ref.takeWhile { it.isLetter() }) result = result * 26 + (ch.uppercaseChar() - 'A' + 1)
        return (result - 1).coerceAtLeast(0)
    }

    private fun parseDocx(file: File): List<DocxBlock> = ZipFile(file).use { zip ->
        val entry = zip.getEntry("word/document.xml") ?: return emptyList()
        val blocks = mutableListOf<DocxBlock>()
        val parser = parser()
        parser.setInput(zip.getInputStream(entry), "UTF-8")
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        var cell = StringBuilder()
        val paragraph = StringBuilder()
        var paragraphStyle = ""
        var inCell = false
        var inParagraph = false
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            val event = parser.next()
            val local = parser.name.orEmpty().substringAfter(':')
            when (event) {
                XmlPullParser.START_TAG -> when (local) {
                    "tbl" -> rows.clear()
                    "tr" -> row = mutableListOf()
                    "tc" -> { cell.clear(); inCell = true }
                    "p" -> { paragraph.clear(); paragraphStyle = ""; inParagraph = true }
                    "pStyle" -> {
                        val count = parser.attributeCount
                        paragraphStyle = (0 until count).firstOrNull { parser.getAttributeName(it).substringAfter(':') == "val" }
                            ?.let { parser.getAttributeValue(it) }.orEmpty()
                    }
                }
                XmlPullParser.TEXT -> if (inParagraph) paragraph.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (local) {
                    "p" -> if (inParagraph) {
                        val text = paragraph.toString().trim()
                        if (inCell) {
                            if (text.isNotEmpty()) { if (cell.isNotEmpty()) cell.append('\n'); cell.append(text) }
                        } else if (text.isNotEmpty()) {
                            val heading = paragraphStyle.contains("Title", true) || paragraphStyle.contains("Heading", true)
                            blocks += DocxBlock.Paragraph(text, heading)
                        }
                        inParagraph = false
                    }
                    "tc" -> { row += cell.toString().trim(); inCell = false }
                    "tr" -> if (row.isNotEmpty()) rows.add(row.toList())
                    "tbl" -> if (rows.isNotEmpty()) blocks += DocxBlock.Table(rows.toList())
                }
            }
        }
        blocks
    }

    private fun parser(): XmlPullParser = XmlPullParserFactory.newInstance().apply {
        isNamespaceAware = false
    }.newPullParser()
}