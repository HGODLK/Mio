package com.deskone.data.workspace

import com.deskone.core.model.DocxBlock
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.SheetPreview
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/** 端内文档解析：Markdown、纯文本、CSV、XLSX、DOCX、PPTX、PDF 与常见图片；不依赖远程服务。 */
object OfficeParser {
    private const val MAX_ZIP_FILE_BYTES = 100L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
    private const val MAX_TEXT_BYTES = 4L * 1024 * 1024

    fun parse(file: File): OfficeDocument {
        if (!file.isFile) return OfficeDocument.Unsupported(file.name, "文件不存在或已无法读取")
        val ext = file.extension.lowercase()
        if (file.length() == 0L) return OfficeDocument.Unsupported(file.name, "文件为空")
        return runCatching {
            when (ext) {
                "md", "markdown" -> OfficeDocument.Markdown(file.readText())
                "txt", "log", "json", "yaml", "yml", "xml", "kt", "kts", "java", "py", "js", "ts", "css", "html", "htm", "sh" -> {
                    if (file.length() > MAX_TEXT_BYTES) OfficeDocument.Unsupported(file.name, "文本文件超过 4MB，无法端内预览")
                    else OfficeDocument.Text(file.readText())
                }
                "csv", "tsv" -> OfficeDocument.Csv(parseCsv(file.readText(), if (ext == "tsv") '\t' else ','))
                "xlsx" -> OfficeDocument.Spreadsheet(parseXlsx(file))
                "docx" -> OfficeDocument.Docx(parseDocx(file))
                "pptx" -> OfficeDocument.Pptx(PptxParser.parse(file))
                "pdf" -> OfficeDocument.Pdf(file.name, 0)
                "png", "jpg", "jpeg", "webp", "gif", "bmp" -> {
                    if (file.length() > MAX_IMAGE_BYTES) OfficeDocument.Unsupported(file.name, "图片超过 16MB，端内预览已停止")
                    else OfficeDocument.Image(file.name, file.readBytes())
                }
                "doc", "xls", "ppt" -> OfficeDocument.Unsupported(file.name, "旧版 Office 格式（.$ext）无法端内还原，请用“分屏精修”交给外部 Office 应用打开")
                else -> OfficeDocument.Unsupported(file.name, "该文件类型暂不支持端内预览")
            }
        }.getOrElse { error ->
            OfficeDocument.Unsupported(file.name, "无法读取或文件已损坏：${error.message ?: "格式不兼容"}")
        }
    }

    fun parseCsv(text: String, delimiter: Char = ','): List<List<String>> {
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
                delimiter -> { row += cell.toString(); cell.clear() }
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

    private data class ParsedSheet(val rows: List<List<String>>, val widths: List<Float>, val merges: List<String>)

    private fun parseXlsx(file: File): List<SheetPreview> {
        require(file.length() <= MAX_ZIP_FILE_BYTES) { "工作簿超过 100MB，端内预览已取消" }
        return ZipFile(file).use { zip ->
            val shared = parseSharedStrings(zip)
            val entries = zip.entries().asSequence().filter { it.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
                .sortedBy { it.name.substringAfter("sheet").substringBefore('.').toIntOrNull() ?: Int.MAX_VALUE }.toList()
            val names = parseWorkbookSheetNames(zip)
            entries.mapIndexed { index, entry ->
                val parsed = parseSheet(zip.getInputStream(entry), shared)
                SheetPreview(names.getOrNull(index) ?: "Sheet${index + 1}", parsed.rows, parsed.widths, parsed.merges)
            }.ifEmpty { listOf(SheetPreview("空工作簿", emptyList())) }
        }
    }

    private fun parseSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val items = mutableListOf<String>()
        val parser = parser(zip.getInputStream(entry))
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
        return items
    }

    private fun parseWorkbookSheetNames(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/workbook.xml") ?: return emptyList()
        val parser = parser(zip.getInputStream(entry))
        val names = mutableListOf<String>()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.next() == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfter(':') == "sheet") {
                names += parser.getAttributeValue(null, "name").orEmpty()
            }
        }
        return names.filter { it.isNotBlank() }
    }

    private fun parseSheet(input: InputStream, shared: List<String>): ParsedSheet {
        val rows = mutableListOf<MutableList<String>>()
        val widths = HashMap<Int, Float>()
        val maxWidths = HashMap<Int, Float>()
        val merges = mutableListOf<String>()
        val parser = parser(input)
        var currentRow = mutableListOf<String>()
        var cellCol = 0
        var cellType = ""
        val value = StringBuilder()
        val inline = StringBuilder()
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
                    "col" -> {
                        val min = parser.getAttributeValue(null, "min")?.toIntOrNull()
                        val max = parser.getAttributeValue(null, "max")?.toIntOrNull()
                        val width = parser.getAttributeValue(null, "width")?.toFloatOrNull()
                        if (min != null && max != null && width != null) {
                            for (col in min..max) if (maxWidths[col] == null) maxWidths[col] = width
                        }
                    }
                    "mergeCell" -> parser.getAttributeValue(null, "ref")?.let { if (it.isNotBlank()) merges += it }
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
                            "str", "e" -> raw
                            else -> raw
                        }
                        while (currentRow.size <= cellCol) currentRow += ""
                        currentRow[cellCol] = text
                    }
                    "row" -> if (currentRow.any { it.isNotBlank() }) rows += currentRow
                }
            }
        }
        val maxCol = maxOf(maxWidths.keys.maxOrNull() ?: 0, rows.maxOfOrNull { it.size } ?: 0)
        for (col in 1..maxCol) maxWidths[col]?.let { widths[col - 1] = it }
        return ParsedSheet(rows, (0 until maxCol).map { widths[it] ?: 14f }, merges)
    }

    private fun columnIndex(ref: String): Int {
        var result = 0
        for (ch in ref.takeWhile { it.isLetter() }) result = result * 26 + (ch.uppercaseChar() - 'A' + 1)
        return (result - 1).coerceAtLeast(0)
    }

    private fun parseDocx(file: File): List<DocxBlock> {
        require(file.length() <= MAX_ZIP_FILE_BYTES) { "文档超过 100MB，端内预览已取消" }
        return ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml") ?: error("DOCX 缺少 word/document.xml")
            val rels = parseDocxImages(zip)
            val blocks = mutableListOf<DocxBlock>()
            val parser = parser(zip.getInputStream(entry))
            val rows = mutableListOf<List<String>>()
            var row = mutableListOf<String>()
            val cell = StringBuilder()
            val paragraph = StringBuilder()
            var paragraphStyle = ""
            var paragraphBold = false
            var paragraphItalic = false
            var paragraphList = false
            var pendingImage: String? = null
            var inCell = false
            var inParagraph = false
            var inRun = false
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                val event = parser.next()
                val local = parser.name.orEmpty().substringAfter(':')
                when (event) {
                    XmlPullParser.START_TAG -> when (local) {
                        "tbl" -> rows.clear()
                        "tr" -> row = mutableListOf()
                        "tc" -> { cell.clear(); inCell = true }
                        "p" -> { paragraph.clear(); paragraphStyle = ""; paragraphBold = false; paragraphItalic = false; paragraphList = false; inParagraph = true }
                        "numPr" -> paragraphList = true
                        "pStyle" -> {
                            val count = parser.attributeCount
                            paragraphStyle = (0 until count).firstOrNull { parser.getAttributeName(it).substringAfter(':') == "val" }
                                ?.let { parser.getAttributeValue(it) }.orEmpty()
                        }
                        "r" -> inRun = true
                        "b" -> if (inRun) paragraphBold = true
                        "i" -> if (inRun) paragraphItalic = true
                        "blip" -> {
                            val rel = (0 until parser.attributeCount).firstNotNullOfOrNull { i ->
                                val name = parser.getAttributeName(i)
                                if (name.substringAfter(':') == "embed") parser.getAttributeValue(i) else null
                            }
                            pendingImage = rel ?: pendingImage
                        }
                        "tab" -> if (inParagraph) paragraph.append('\t')
                    }
                    XmlPullParser.TEXT -> if (inParagraph) paragraph.append(parser.text.orEmpty())
                    XmlPullParser.END_TAG -> when (local) {
                        "r" -> inRun = false
                        "p" -> if (inParagraph) {
                            val text = paragraph.toString().trim()
                            if (inCell) {
                                if (text.isNotEmpty()) { if (cell.isNotEmpty()) cell.append('\n'); cell.append(text) }
                            } else {
                                if (text.isNotEmpty()) {
                                    val heading = paragraphStyle.contains("Title", true) || paragraphStyle.contains("Heading", true)
                                    blocks += DocxBlock.Paragraph(if (paragraphList) "• $text" else text, heading, paragraphBold, paragraphItalic)
                                }
                                val rel = pendingImage
                                if (rel != null) {
                                    val mediaPath = rels[rel]
                                    val bytes = mediaPath?.let { path ->
                                        zip.getEntry(path)?.let { imageEntry ->
                                            if (imageEntry.size in 1..MAX_IMAGE_BYTES) runCatching { zip.getInputStream(imageEntry).use { it.readBytes() } }.getOrNull() else null
                                        }
                                    }
                                    if (bytes != null) blocks += DocxBlock.Image(bytes)
                                    pendingImage = null
                                }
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
    }

    private fun parseDocxImages(zip: ZipFile): Map<String, String> {
        val entry = zip.getEntry("word/_rels/document.xml.rels") ?: return emptyMap()
        val result = HashMap<String, String>()
        val parser = parser(zip.getInputStream(entry))
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.next() == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfter(':') == "Relationship") {
                val id = parser.getAttributeValue(null, "Id") ?: continue
                val target = parser.getAttributeValue(null, "Target") ?: continue
                val path = when {
                    target.startsWith("/") -> target.removePrefix("/")
                    target.startsWith("../") -> "word/" + target.removePrefix("../")
                    else -> "word/$target"
                }
                if (path.startsWith("word/media/")) result[id] = path
            }
        }
        return result
    }

    private fun parser(input: InputStream): XmlPullParser {
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
        parser.setInput(input, "UTF-8")
        return parser
    }
}
