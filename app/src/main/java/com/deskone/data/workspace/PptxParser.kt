package com.deskone.data.workspace

import com.deskone.core.model.PptxAlign
import com.deskone.core.model.PptxElement
import com.deskone.core.model.PptxParagraph
import com.deskone.core.model.PptxPresentation
import com.deskone.core.model.PptxRun
import com.deskone.core.model.PptxSlide
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.math.roundToLong

/**
 * 端内 PPTX 解析：读取真实幻灯片尺寸、幻灯片顺序、背景、文本框/基础形状、图片与常见样式。
 * 复杂动画、SmartArt、图表和嵌入对象不在此还原，界面会明确提示预览边界。
 */
object PptxParser {
    private const val MAX_XML_CHARS = 12_000_000
    private const val MAX_TOTAL_IMAGE_BYTES = 24 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
    private val defaultTheme = mapOf(
        "dk1" to 0xFF000000.toInt(), "lt1" to 0xFFFFFFFF.toInt(), "dk2" to 0xFF44546A.toInt(),
        "lt2" to 0xFFE7E6E6.toInt(), "accent1" to 0xFF4472C4.toInt(), "accent2" to 0xFFED7D31.toInt(),
        "accent3" to 0xFFA5A5A5.toInt(), "accent4" to 0xFFFFC000.toInt(), "accent5" to 0xFF5B9BD5.toInt(),
        "accent6" to 0xFF70AD47.toInt(), "hlink" to 0xFF0563C1.toInt(), "folHlink" to 0xFF954F72.toInt(),
        "tx1" to 0xFF000000.toInt(), "bg1" to 0xFFFFFFFF.toInt(), "tx2" to 0xFF44546A.toInt(), "bg2" to 0xFFE7E6E6.toInt(),
    )

    fun parse(file: File): PptxPresentation {
        require(file.length() <= 100L * 1024 * 1024) { "PPTX 文件超过 100MB，端内预览已取消" }
        ZipFile(file).use { zip ->
            val warnings = ArrayList<String>()
            val theme = parseTheme(zip)
            val size = parseSlideSize(zip)
            val slideEntries = slideOrder(zip)
            if (slideEntries.isEmpty()) error("PPTX 中没有可预览的幻灯片")
            var imageBytesUsed = 0L
            val slides = slideEntries.mapIndexed { index, entry ->
                val rels = parseRelationships(zip, "ppt/slides/_rels/${entry.name.substringAfterLast('/')}.rels", "ppt/slides")
                val parsed = parseSlide(zip, entry, rels, theme, index + 1, warnings) { name ->
                    val bytes = if (imageBytesUsed + name.second > MAX_TOTAL_IMAGE_BYTES || name.second > MAX_IMAGE_BYTES) null else {
                        runCatching { zip.getEntry(name.first)?.let { entry -> zip.getInputStream(entry).use { it.readBytes() } } }.getOrNull()
                    }
                    if (bytes != null) imageBytesUsed += bytes.size
                    bytes
                }
                parsed.copy(
                    elements = parsed.elements.map { element ->
                        when (element) {
                            is PptxElement.Shape -> element.copy(
                                x = element.x / size.first, y = element.y / size.second,
                                width = element.width / size.first, height = element.height / size.second,
                            )
                            is PptxElement.Picture -> element.copy(
                                x = element.x / size.first, y = element.y / size.second,
                                width = element.width / size.first, height = element.height / size.second,
                            )
                        }
                    },
                )
            }
            return PptxPresentation(size.first.roundToLong(), size.second.roundToLong(), slides, warnings.distinct())
        }
    }

    private fun parseSlideSize(zip: ZipFile): Pair<Float, Float> {
        val entry = zip.getEntry("ppt/presentation.xml") ?: return 12192000f to 6858000f
        val parser = xml(zip.getInputStream(entry))
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.next() == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfter(':') == "sldSz") {
                val cx = parser.getAttributeValue(null, "cx")?.toFloatOrNull()
                val cy = parser.getAttributeValue(null, "cy")?.toFloatOrNull()
                if (cx != null && cy != null && cx > 0 && cy > 0) return cx to cy
            }
        }
        return 12192000f to 6858000f
    }

    private fun slideOrder(zip: ZipFile): List<ZipEntry> {
        val byName = zip.entries().asSequence().filter { it.name.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .associateBy { it.name }
        val rels = parseRelationships(zip, "ppt/_rels/presentation.xml.rels", "ppt")
        val ordered = ArrayList<ZipEntry>()
        val pres = zip.getEntry("ppt/presentation.xml")
        if (pres != null) {
            val parser = xml(zip.getInputStream(pres))
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.next() == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfter(':') == "sldId") {
                    var target: String? = null
                    for (i in 0 until parser.attributeCount) {
                        val attrName = parser.getAttributeName(i)
                        if (attrName == "r:id" || (attrName.substringAfter(':') == "id" && parser.getAttributeValue(i).startsWith("rId"))) {
                            target = rels[parser.getAttributeValue(i)]
                        }
                    }
                    target?.let { byName[it] }?.let { entry -> if (entry !in ordered) ordered += entry }
                }
            }
        }
        if (ordered.isEmpty()) {
            ordered += byName.values.sortedBy { it.name.substringAfter("slide").substringBefore('.') .toIntOrNull() ?: Int.MAX_VALUE }
        } else if (ordered.size < byName.size) {
            byName.values.filter { it !in ordered }.sortedBy { it.name }.forEach { ordered += it }
        }
        return ordered
    }

    private fun parseTheme(zip: ZipFile): Map<String, Int> {
        val result = defaultTheme.toMutableMap()
        val entry = zip.entries().asSequence().firstOrNull { it.name.matches(Regex("ppt/theme/theme\\d+\\.xml")) } ?: return result
        val parser = xml(zip.getInputStream(entry))
        var current: String? = null
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            val event = parser.next()
            val local = parser.name.orEmpty().substringAfter(':')
            if (event == XmlPullParser.START_TAG) {
                when (local) {
                    "dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink" -> current = local
                    "srgbClr" -> parser.getAttributeValue(null, "val")?.let { parseHex(it) }?.let { if (current != null) result[current!!] = it }
                    "sysClr" -> parser.getAttributeValue(null, "lastClr")?.let { parseHex(it) }?.let { if (current != null) result[current!!] = it }
                    "clrMap" -> {
                        val tx1 = parser.getAttributeValue(null, "tx1") ?: "dk1"; val bg1 = parser.getAttributeValue(null, "bg1") ?: "lt1"
                        result["tx1"] = result[tx1] ?: result["dk1"] ?: result["tx1"]!!
                        result["bg1"] = result[bg1] ?: result["lt1"] ?: result["bg1"]!!
                    }
                }
            } else if (event == XmlPullParser.END_TAG && local == current) {
                current = null
            }
        }
        return result
    }

    private fun parseRelationships(zip: ZipFile, path: String, baseDir: String): Map<String, String> {
        val entry = zip.getEntry(path) ?: return emptyMap()
        val result = HashMap<String, String>()
        val parser = xml(zip.getInputStream(entry))
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.next() == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfter(':') == "Relationship") {
                val id = parser.getAttributeValue(null, "Id") ?: continue
                val target = parser.getAttributeValue(null, "Target") ?: continue
                val type = parser.getAttributeValue(null, "Type") ?: ""
                val resolved = when {
                    target.startsWith("/") -> target.removePrefix("/")
                    target.startsWith("../") -> baseDir.substringBeforeLast('/') + "/" + target.removePrefix("../")
                    else -> "$baseDir/$target"
                }
                result[id] = resolved
            }
        }
        return result
    }

    private class MutableShape(var id: String) {
        var x = 0f; var y = 0f; var w = 0f; var h = 0f; var rotation = 0f
        var preset = "rect"; var fill: Int? = null; var line: Int? = null
        val paragraphs = ArrayList<PptxParagraph>()
        var paragraphAlign = PptxAlign.LEFT
        var paragraphBullet = false
        val runs = ArrayList<PptxRun>()
        var currentRun: MutableRun? = null
    }

    private data class MutableRun(
        var text: String = "", var sizePt: Float = 18f, var bold: Boolean = false, var italic: Boolean = false,
        var color: Int? = null, var font: String? = null,
    )

    private class MutablePicture(var id: String) { var x = 0f; var y = 0f; var w = 0f; var h = 0f; var rotation = 0f; var relId: String? = null; var alt = "" }

    private fun parseSlide(
        zip: ZipFile,
        entry: ZipEntry,
        rels: Map<String, String>,
        theme: Map<String, Int>,
        index: Int,
        warnings: MutableList<String>,
        imageLoader: (Pair<String, Long>) -> ByteArray?,
    ): PptxSlide {
        val parser = xml(zip.getInputStream(entry))
        var bg: Int? = null
        val elements = ArrayList<PptxElement>()
        val entries = linkedSetOf<String>()
        var entranceDepth = -1
        var shape: MutableShape? = null
        var picture: MutablePicture? = null
        var inBg = false
        var inXfrm = false
        var inLine = false
        var inTxBody = false
        var inParagraph = false
        var inRPr = false
        var inText = false
        var currentElementDepth = 0
        var shapeDepth = -1
        var picDepth = -1
        var shapeCounter = 0
        var picCounter = 0
        var altDepth = 0
        var depth = 0

        fun resolveColor(value: String?): Int? = if (value == null) null else parseHex(value) ?: theme[value]

        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            val event = parser.next()
            val local = parser.name.orEmpty().substringAfter(':')
            if (event == XmlPullParser.START_TAG) {
                depth++
                when (local) {
                    "bg" -> inBg = true
                    "sp" -> {
                        shapeCounter++
                        shape = MutableShape(parser.getAttributeValue(null, "id") ?: "sp$shapeCounter")
                        shapeDepth = depth
                    }
                    "pic" -> {
                        picCounter++
                        picture = MutablePicture(parser.getAttributeValue(null, "id") ?: "pic$picCounter")
                        picDepth = depth
                    }
                    "off" -> if (inXfrm) {
                        val x = parser.getAttributeValue(null, "x")?.toFloatOrNull() ?: 0f
                        val y = parser.getAttributeValue(null, "y")?.toFloatOrNull() ?: 0f
                        shape?.let { it.x = x; it.y = y } ?: picture?.let { it.x = x; it.y = y }
                    }
                    "ext" -> if (inXfrm) {
                        val cx = parser.getAttributeValue(null, "cx")?.toFloatOrNull() ?: 0f
                        val cy = parser.getAttributeValue(null, "cy")?.toFloatOrNull() ?: 0f
                        shape?.let { it.w = cx; it.h = cy } ?: picture?.let { it.w = cx; it.h = cy }
                    }
                    "xfrm" -> {
                        inXfrm = true
                        val rot = parser.getAttributeValue(null, "rot")?.toFloatOrNull()
                        if (rot != null) {
                            if (shape != null) shape!!.rotation = rot / 60000f
                            else if (picture != null) picture!!.rotation = rot / 60000f
                        }
                    }
                    "prstGeom" -> if (shape != null) shape!!.preset = parser.getAttributeValue(null, "prst") ?: "rect"
                    "ln" -> if (shape != null) inLine = true
                    "solidFill" -> Unit
                    "srgbClr", "schemeClr", "sysClr" -> {
                        val raw = parser.getAttributeValue(null, "val") ?: parser.getAttributeValue(null, "lastClr")
                        val color = resolveColor(raw)
                        if (color != null) {
                            when {
                                inBg && shape == null && picture == null -> bg = color
                                shape != null && inLine -> shape!!.line = color
                                shape != null && inRPr && shape!!.currentRun != null -> shape!!.currentRun!!.color = color
                                shape != null && !inTxBody -> shape!!.fill = color
                            }
                        }
                    }
                    "txBody" -> if (shape != null) inTxBody = true
                    "p" -> if (inTxBody && shape != null) {
                        inParagraph = true
                        shape!!.runs.clear()
                        shape!!.paragraphAlign = PptxAlign.LEFT
                        shape!!.paragraphBullet = false
                    }
                    "pPr" -> if (inParagraph && shape != null) {
                        shape!!.paragraphAlign = when (parser.getAttributeValue(null, "algn")) {
                            "ctr" -> PptxAlign.CENTER; "r" -> PptxAlign.RIGHT; else -> PptxAlign.LEFT
                        }
                    }
                    "buChar", "buAutoNum" -> if (inParagraph && shape != null) shape!!.paragraphBullet = true
                    "r" -> if (inParagraph && shape != null) shape!!.currentRun = MutableRun()
                    "rPr" -> {
                        inRPr = true
                        if (shape?.currentRun != null) {
                            val run = shape!!.currentRun!!
                            parser.getAttributeValue(null, "sz")?.toFloatOrNull()?.let { run.sizePt = it / 100f }
                            run.bold = parser.getAttributeValue(null, "b") == "1" || parser.getAttributeValue(null, "b") == "true"
                            run.italic = parser.getAttributeValue(null, "i") == "1" || parser.getAttributeValue(null, "i") == "true"
                        }
                    }
                    "latin", "ea" -> shape?.currentRun?.let { run -> parser.getAttributeValue(null, "typeface")?.let { run.font = it } }
                    "t" -> if (shape != null) inText = true
                    "br" -> shape?.currentRun?.let { it.text += "\n" }
                    "blip" -> if (picture != null) {
                        picture!!.relId = (0 until parser.attributeCount).firstNotNullOfOrNull { i ->
                            val name = parser.getAttributeName(i)
                            if (name == "r:embed" || name.substringAfter(':') == "embed") parser.getAttributeValue(i) else null
                        }
                    }
                    "cNvPr" -> {
                        parser.getAttributeValue(null, "id")?.let { id -> picture?.id = id; shape?.id = id }
                        picture?.alt = parser.getAttributeValue(null, "descr") ?: parser.getAttributeValue(null, "title") ?: ""
                    }
                    "cTn" -> if (parser.getAttributeValue(null, "presetClass") == "entr") entranceDepth = parser.depth
                    "spTgt" -> if (entranceDepth > 0) parser.getAttributeValue(null, "spid")?.let { entries.add(it) }
                }
            } else if (event == XmlPullParser.TEXT) {
                if (inText && inRPr.not() && shape?.currentRun != null) shape!!.currentRun!!.text += parser.text.orEmpty()
                if (inText && shape?.currentRun == null && shape != null) shape!!.currentRun = MutableRun(text = parser.text.orEmpty())
            } else if (event == XmlPullParser.END_TAG) {
                when (local) {
                    "cTn" -> if (parser.depth == entranceDepth) entranceDepth = -1
                    "t" -> inText = false
                    "rPr" -> inRPr = false
                    "r" -> if (shape != null && shape!!.currentRun != null) {
                        val run = shape!!.currentRun!!
                        if (run.text.isNotEmpty()) shape!!.runs += PptxRun(run.text, run.sizePt, run.bold, run.italic, run.color, run.font)
                        shape!!.currentRun = null
                    }
                    "p" -> if (inParagraph && shape != null) {
                        if (shape!!.runs.isNotEmpty()) shape!!.paragraphs += PptxParagraph(
                            shape!!.runs.toList(), shape!!.paragraphAlign, shape!!.paragraphBullet,
                        )
                        shape!!.runs.clear()
                        inParagraph = false
                    }
                    "txBody" -> inTxBody = false
                    "ln" -> inLine = false
                    "xfrm" -> inXfrm = false
                    "bg" -> inBg = false
                    "sp" -> if (shape != null && depth == shapeDepth) {
                        val current = shape!!
                        if (current.w > 0f && current.h > 0f) {
                            elements += PptxElement.Shape(
                                id = current.id, x = current.x, y = current.y, width = current.w, height = current.h,
                                rotation = current.rotation, preset = current.preset, fillArgb = current.fill,
                                lineArgb = current.line, paragraphs = current.paragraphs.toList(),
                            )
                        }
                        shape = null
                        inTxBody = false; inParagraph = false; inRPr = false; inLine = false; inXfrm = false
                    }
                    "pic" -> if (picture != null && depth == picDepth) {
                        val current = picture!!
                        val media = current.relId?.let { rels[it] }
                        if (media != null && current.w > 0f && current.h > 0f) {
                            val entryName = media
                            val image = imageLoader(entryName to (zip.getEntry(entryName)?.size ?: 0L))
                            if (image != null) {
                                elements += PptxElement.Picture(
                                    id = current.id, x = current.x, y = current.y, width = current.w, height = current.h,
                                    rotation = current.rotation, bytes = image, alt = current.alt,
                                )
                            } else warnings += "部分图片过大或无法读取，已跳过"
                        }
                        picture = null
                    }
                }
                depth--
            }
        }
        return PptxSlide(index, bg, elements, entranceOrder = entries.toList())
    }

    private fun parseHex(value: String?): Int? {
        if (value.isNullOrBlank()) return null
        val clean = value.trim().removePrefix("#")
        return runCatching {
            when (clean.length) {
                6 -> (0xFF000000L or clean.toLong(16)).toInt()
                8 -> clean.toLong(16).toInt()
                else -> null
            }
        }.getOrNull()
    }

    private fun xml(input: java.io.InputStream): XmlPullParser {
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
        parser.setInput(input, "UTF-8")
        return parser
    }
}
