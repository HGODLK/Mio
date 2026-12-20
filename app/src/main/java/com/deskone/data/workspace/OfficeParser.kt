package com.deskone.data.workspace

import com.deskone.core.model.DocxBlock
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.SheetPreview
import com.deskone.core.model.WorkspaceFile
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/** 文档工作台的文件类型分类：决定解析分派、文档列表筛选与外部打开时的 MIME。 */
enum class OfficeFileKind {
    MARKDOWN, TEXT, CSV, SPREADSHEET, DOCX, PPTX, PDF, IMAGE, AUDIO, VIDEO, LEGACY_OFFICE, UNSUPPORTED
}

/**
 * 端内预览支持的文件类型纯逻辑：扩展名统一按小写、不带点匹配。
 * 音视频只做分类与 MIME 映射，实际能否解码由系统 MediaPlayer 决定（不支持的编码会返回可读错误）。
 */
object OfficeFileTypes {
    fun isOffice(path: String) = when (kindOf(path)) {
        OfficeFileKind.CSV, OfficeFileKind.SPREADSHEET, OfficeFileKind.DOCX, OfficeFileKind.PPTX, OfficeFileKind.LEGACY_OFFICE -> true
        else -> false
    }

    val IMAGE_EXTENSIONS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    /** 系统 MediaPlayer 可尝试解码的常见音频扩展名。 */
    val AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "wav", "m4a", "aac", "ogg", "oga", "opus", "flac",
        "amr", "awb", "mid", "midi", "xmf", "mxmf", "rtttl", "rtx", "imy",
        "mka", "wma", "3ga",
    )

    /**
     * 系统 MediaPlayer/VideoView 可尝试解码的常见视频扩展名。
     * 注意不收录 .ts / .mts：它们常被用作 TypeScript 源码扩展名，这里只保留无歧义的 .m2ts 作为 MPEG-TS 视频。
     */
    val VIDEO_EXTENSIONS: Set<String> = setOf(
        "mp4", "m4v", "webm", "mkv", "mov", "3gp", "3g2", "m2ts",
        "avi", "flv", "wmv", "mpg", "mpeg", "ogv",
    )

    private val MARKDOWN_EXTENSIONS = setOf("md", "markdown")
    private val TEXT_EXTENSIONS = setOf(
        "txt", "log", "json", "yaml", "yml", "xml", "kt", "kts", "java", "py", "js", "ts", "css", "html", "htm", "sh",
    )
    private val CSV_EXTENSIONS = setOf("csv", "tsv")
    private val LEGACY_OFFICE_EXTENSIONS = setOf(
        "doc", "xls", "ppt", "odt", "ods", "odp", "ott", "ots", "otp", "rtf", "xlsb",
        "docm", "xlsm", "pptm", "dot", "dotx", "dotm", "xlt", "xltx", "xltm", "pot", "potx", "potm",
        "pps", "ppsx", "ppsm",
    )

    /** 文档工作台列表收录的扩展名：原有文档类型 + 图片 + 音频 + 视频（含旧版 Office，进入后给出明确提示）。 */
    val LISTED_EXTENSIONS: Set<String> =
        setOf("md", "markdown", "txt", "csv", "tsv", "xlsx", "docx", "pptx", "pdf") +
            LEGACY_OFFICE_EXTENSIONS + IMAGE_EXTENSIONS + AUDIO_EXTENSIONS + VIDEO_EXTENSIONS

    /** 取文件名部分的小写扩展名（不带点）；没有扩展名时返回空字符串。 */
    fun extensionOf(path: String): String =
        path.substringAfterLast('/').substringAfterLast('\\').substringAfterLast('.', "").lowercase()

    fun kindOf(path: String): OfficeFileKind = when (extensionOf(path)) {
        in MARKDOWN_EXTENSIONS -> OfficeFileKind.MARKDOWN
        in TEXT_EXTENSIONS -> OfficeFileKind.TEXT
        in CSV_EXTENSIONS -> OfficeFileKind.CSV
        "xlsx" -> OfficeFileKind.SPREADSHEET
        "docx" -> OfficeFileKind.DOCX
        "pptx" -> OfficeFileKind.PPTX
        "pdf" -> OfficeFileKind.PDF
        in IMAGE_EXTENSIONS -> OfficeFileKind.IMAGE
        in AUDIO_EXTENSIONS -> OfficeFileKind.AUDIO
        in VIDEO_EXTENSIONS -> OfficeFileKind.VIDEO
        in LEGACY_OFFICE_EXTENSIONS -> OfficeFileKind.LEGACY_OFFICE
        else -> OfficeFileKind.UNSUPPORTED
    }

    /** 是否应出现在 Office 工作台的文档/媒体列表中，并允许被选中预览。 */
    fun isListed(path: String): Boolean = extensionOf(path) in LISTED_EXTENSIONS

    /** 文档列表筛选纯逻辑：只保留非目录且属于工作台可列出类型的文件，保持原顺序。 */
    fun filterListed(files: List<WorkspaceFile>): List<WorkspaceFile> =
        files.filter { !it.isDirectory && isListed(it.relativePath) }

    /** 供“用…打开”、分享等外部 Intent 使用的 MIME；未知类型保持通配符以沿用系统选择器行为。 */
    fun mimeTypeOf(path: String): String = when (extensionOf(path)) {
        "md", "markdown" -> "text/markdown"
        "txt", "log", "kt", "kts", "java", "py", "ts", "sh" -> "text/plain"
        "json" -> "application/json"
        "yaml", "yml" -> "application/yaml"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js" -> "text/javascript"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xls" -> "application/vnd.ms-excel"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "doc" -> "application/msword"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "ppt", "pot", "pps" -> "application/vnd.ms-powerpoint"
        "odt" -> "application/vnd.oasis.opendocument.text"
        "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
        "odp" -> "application/vnd.oasis.opendocument.presentation"
        "ott" -> "application/vnd.oasis.opendocument.text-template"
        "ots" -> "application/vnd.oasis.opendocument.spreadsheet-template"
        "otp" -> "application/vnd.oasis.opendocument.presentation-template"
        "dot" -> "application/msword"
        "xlt" -> "application/vnd.ms-excel"
        "dotx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.template"
        "xltx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.template"
        "potx" -> "application/vnd.openxmlformats-officedocument.presentationml.template"
        "ppsx" -> "application/vnd.openxmlformats-officedocument.presentationml.slideshow"
        "docm" -> "application/vnd.ms-word.document.macroEnabled.12"
        "dotm" -> "application/vnd.ms-word.template.macroEnabled.12"
        "xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12"
        "xlsb" -> "application/vnd.ms-excel.sheet.binary.macroEnabled.12"
        "xltm" -> "application/vnd.ms-excel.template.macroEnabled.12"
        "pptm" -> "application/vnd.ms-powerpoint.presentation.macroEnabled.12"
        "potm" -> "application/vnd.ms-powerpoint.template.macroEnabled.12"
        "ppsm" -> "application/vnd.ms-powerpoint.slideshow.macroEnabled.12"
        "rtf" -> "application/rtf"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "oga", "opus" -> "audio/ogg"
        "flac" -> "audio/flac"
        "amr" -> "audio/amr"
        "awb" -> "audio/amr-wb"
        "mid", "midi", "xmf", "mxmf", "rtttl", "rtx", "imy" -> "audio/midi"
        "mka" -> "audio/x-matroska"
        "wma" -> "audio/x-ms-wma"
        "3ga" -> "audio/3gpp"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "3g2" -> "video/3gpp2"
        "m2ts" -> "video/mp2t"
        "avi" -> "video/x-msvideo"
        "flv" -> "video/x-flv"
        "wmv" -> "video/x-ms-wmv"
        "mpg", "mpeg" -> "video/mpeg"
        "ogv" -> "video/ogg"
        else -> "*/*"
    }
}

/** 端内文档解析：Markdown、纯文本、CSV、XLSX、DOCX、PPTX、PDF、常见图片与音视频元信息；不依赖远程服务。 */
object OfficeParser {
    private const val MAX_ZIP_FILE_BYTES = 100L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
    private const val MAX_TEXT_BYTES = 4L * 1024 * 1024

    fun parse(file: File): OfficeDocument {
        if (!file.isFile) return OfficeDocument.Unsupported(file.name, "文件不存在或已无法读取")
        val ext = OfficeFileTypes.extensionOf(file.name)
        if (file.length() == 0L) return OfficeDocument.Unsupported(file.name, "文件为空")
        return runCatching {
            when (OfficeFileTypes.kindOf(file.name)) {
                OfficeFileKind.MARKDOWN -> OfficeDocument.Markdown(file.readText())
                OfficeFileKind.TEXT -> {
                    if (file.length() > MAX_TEXT_BYTES) OfficeDocument.Unsupported(file.name, "文本文件超过 4MB，无法端内预览")
                    else OfficeDocument.Text(file.readText())
                }
                OfficeFileKind.CSV -> OfficeDocument.Csv(parseCsv(file.readText(), if (ext == "tsv") '\t' else ','))
                OfficeFileKind.SPREADSHEET -> OfficeDocument.Spreadsheet(parseXlsx(file))
                OfficeFileKind.DOCX -> OfficeDocument.Docx(parseDocx(file))
                OfficeFileKind.PPTX -> OfficeDocument.Pptx(PptxParser.parse(file))
                OfficeFileKind.PDF -> OfficeDocument.Pdf(file.name, 0)
                OfficeFileKind.IMAGE -> {
                    if (file.length() > MAX_IMAGE_BYTES) OfficeDocument.Unsupported(file.name, "图片超过 16MB，端内预览已停止")
                    else OfficeDocument.Image(file.name, file.readBytes())
                }
                // 音视频不读取文件内容、不限制字节上限：只把本地绝对路径交给系统播放器流式解码。
                OfficeFileKind.AUDIO -> OfficeDocument.Audio(
                    fileName = file.name,
                    absolutePath = file.absolutePath,
                    mimeType = OfficeFileTypes.mimeTypeOf(file.name),
                    sizeBytes = file.length(),
                )
                OfficeFileKind.VIDEO -> OfficeDocument.Video(
                    fileName = file.name,
                    absolutePath = file.absolutePath,
                    mimeType = OfficeFileTypes.mimeTypeOf(file.name),
                    sizeBytes = file.length(),
                )
                OfficeFileKind.LEGACY_OFFICE -> OfficeDocument.Unsupported(file.name, "快速预览不支持 .$ext，请切换至 Collabora 或选择“用…打开”")
                OfficeFileKind.UNSUPPORTED -> OfficeDocument.Unsupported(file.name, unsupportedMessage(ext))
            }
        }.getOrElse { error ->
            OfficeDocument.Unsupported(file.name, "无法读取或文件已损坏：${error.message ?: "格式不兼容"}")
        }
    }

    /** 未知或不支持的扩展名给出明确原因，而不是笼统一句失败。 */
    private fun unsupportedMessage(ext: String): String = when (ext) {
        "" -> "无法识别文件格式（缺少扩展名），该文件类型暂不支持端内预览"
        "svg", "tif", "tiff", "heic", "heif", "avif", "ico", "psd", "raw", "dng" ->
            "暂不支持 .$ext 图片的端内预览（支持 PNG、JPEG、WebP、GIF、BMP），可用“用…打开”交给外部应用打开"
        else -> "该文件类型暂不支持端内预览（.$ext）"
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
            var font: String? = null
            var size: Float? = null
            var align: String? = null
            var color: Int? = null
            fun attr(name: String) = (0 until parser.attributeCount).firstOrNull {
                parser.getAttributeName(it).substringAfter(':') == name
            }?.let { parser.getAttributeValue(it) }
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
                        "p" -> { paragraph.clear(); font = null; size = null; align = null; color = null; paragraphStyle = ""; paragraphBold = false; paragraphItalic = false; paragraphList = false; inParagraph = true }
                        "rFonts" -> if (font == null) font = attr("eastAsia") ?: attr("ascii")
                        "sz" -> if (size == null) size = attr("val")?.toFloatOrNull()?.takeIf { it.isFinite() }?.div(2f)?.coerceIn(8f, 48f)
                        "jc" -> align = attr("val")
                        "color" -> if (color == null) color = attr("val")?.takeIf { it.length == 6 }?.toIntOrNull(16)?.or(0xff000000.toInt())
                        "br" -> if (inRun) paragraph.append('\n')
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
                                    blocks += DocxBlock.Paragraph(if (paragraphList) "• $text" else text, heading, paragraphBold, paragraphItalic, font, size, align, color)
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
