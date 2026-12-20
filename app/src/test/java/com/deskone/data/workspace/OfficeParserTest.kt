package com.deskone.data.workspace

import java.util.Base64
import com.deskone.core.model.DocxBlock
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.PptxElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeParserTest {
    @Test fun 文档和办公文件分组并保留多级父目录() {
        assertTrue(OfficeFileTypes.isOffice("预算.XLSX"))
        for (ext in listOf("docm", "XLSB", "PPSX", "odt", "ods", "odp", "ott", "ots", "otp", "rtf")) {
            val file = "测试.$ext"
            assertTrue(file, OfficeFileTypes.isOffice(file))
            assertTrue(file, com.deskone.state.supportsCollabora(file))
            assertTrue(file, OfficeFileTypes.mimeTypeOf(file) != "application/octet-stream")
        }
        assertTrue(!OfficeFileTypes.isOffice("说明.md"))
        assertTrue(!OfficeFileTypes.isOffice("参考.pdf"))
        assertEquals(listOf("a", "a/b"), com.deskone.ui.office.officeFolders(listOf("a/b/表格.xlsx", "a/报告.docx", "模板.pptx")))
    }

    @get:Rule val temp = TemporaryFolder()

    private fun zip(file: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, bytes) ->
                out.putNextEntry(ZipEntry(name)); out.write(bytes); out.closeEntry()
            }
        }
    }
    private fun zip(file: File, entries: Map<String, String>, bytes: Map<String, ByteArray> = emptyMap()) {
        zip(file, entries.mapValues { it.value.toByteArray() } + bytes)
    }

    private fun png(): ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMB/axqS1sAAAAASUVORK5CYII=",
    )

    private fun pptxFixture(): File {
        val file = File(temp.root, "高效沟通的艺术.pptx")
        val presentation = """<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><p:sldIdLst><p:sldId id="256" r:id="rId2"/></p:sldIdLst><p:sldSz cx="12192000" cy="6858000"/></p:presentation>"""
        val presRels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/></Relationships>"""
        val slide = """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="112233"/></a:solidFill></p:bgPr></p:bg><p:spTree><p:sp><p:nvSpPr><p:cNvPr id="2" name="标题"/></p:nvSpPr><p:spPr><a:xfrm><a:off x="1219200" y="685800"/><a:ext cx="6096000" cy="1371600"/></a:xfrm><a:prstGeom prst="rect"/><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></p:spPr><p:txBody><a:bodyPr/><a:p><a:pPr algn="ctr"/><a:r><a:rPr sz="3600" b="1"><a:solidFill><a:srgbClr val="FF0000"/></a:solidFill><a:latin typeface="Arial"/></a:rPr><a:t>高效沟通</a:t></a:r></a:p></p:txBody></p:sp><p:pic><p:nvPicPr><p:cNvPr id="3" name="图片" descr="封面图"/></p:nvPicPr><p:blipFill><a:blip r:embed="rId1"/></p:blipFill><p:spPr><a:xfrm><a:off x="6096000" y="2743200"/><a:ext cx="3048000" cy="3048000"/></a:xfrm><a:prstGeom prst="rect"/></p:spPr></p:pic></p:spTree></p:cSld><p:timing><p:cTn presetClass="entr"><p:spTgt spid="2"/></p:cTn><p:cTn presetClass="exit"><p:spTgt spid="3"/></p:cTn></p:timing></p:sld>"""
        val slideRels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image1.png"/></Relationships>"""
        zip(file, mapOf(
            "ppt/presentation.xml" to presentation, "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slide, "ppt/slides/_rels/slide1.xml.rels" to slideRels,
        ), mapOf("ppt/media/image1.png" to png()))
        return file
    }

    @Test fun pptxDiscoversRealSlidesSizeTextStylesShapesAndImages() {
        val document = OfficeParser.parse(pptxFixture())
        assertTrue(document is OfficeDocument.Pptx)
        val presentation = (document as OfficeDocument.Pptx).presentation
        assertEquals(12192000L, presentation.widthEmu)
        assertEquals(6858000L, presentation.heightEmu)
        assertEquals(1, presentation.slides.size)
        val slide = presentation.slides.single()
        assertEquals(listOf("2"), slide.entranceOrder)
        assertEquals("2", slide.elements.first().id)
        assertEquals(0xFF112233.toInt(), slide.backgroundArgb)
        val shape = slide.elements.filterIsInstance<PptxElement.Shape>().single()
        assertEquals("rect", shape.preset)
        assertEquals(0xFFFFFFFF.toInt(), shape.fillArgb)
        assertEquals(0.1f, shape.x, 0.001f)
        val paragraph = shape.paragraphs.single()
        assertEquals(com.deskone.core.model.PptxAlign.CENTER, paragraph.align)
        val run = paragraph.runs.single()
        assertEquals("高效沟通", run.text)
        assertEquals(36f, run.fontSizePt, 0.01f)
        assertTrue(run.bold)
        assertEquals(0xFFFF0000.toInt(), run.colorArgb)
        val picture = slide.elements.filterIsInstance<PptxElement.Picture>().single()
        assertTrue(picture.bytes.isNotEmpty())
        assertEquals("封面图", picture.alt)
    }

    @Test fun xlsxReadsSheetNamesSharedStringsInlineBooleansMergesAndColumnWidths() {
        val file = File(temp.root, "工作簿.xlsx")
        val shared = """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>中文姓名</t></si><si><t>张三</t></si></sst>"""
        val workbook = """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets><sheet name="数据 表" sheetId="1"/></sheets></workbook>"""
        val sheet = """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols><col min="1" max="1" width="24" customWidth="1"/></cols><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="inlineStr"><is><t>备注</t></is></c></row><row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2" t="b"><v>1</v></c><c r="C2"><v>3.14</v></c></row></sheetData><mergeCells count="1"><mergeCell ref="A1:B1"/></mergeCells></worksheet>"""
        zip(file, mapOf("xl/sharedStrings.xml" to shared, "xl/workbook.xml" to workbook, "xl/worksheets/sheet1.xml" to sheet))
        val document = OfficeParser.parse(file) as OfficeDocument.Spreadsheet
        val preview = document.sheets.single()
        assertEquals("数据 表", preview.name)
        assertEquals(listOf(listOf("中文姓名", "备注"), listOf("张三", "TRUE", "3.14")), preview.rows)
        assertEquals(listOf("A1:B1"), preview.mergedCells)
        assertEquals(24f, preview.columnWidths[0], 0.01f)
        assertEquals(14f, preview.columnWidths[1], 0.01f)
    }

    @Test fun docxReadsParagraphsStylesTablesListsAndImages() {
        val file = File(temp.root, "合同.docx")
        val document = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:rPr><w:b/><w:rFonts w:eastAsia="宋体"/><w:sz w:val="32"/></w:rPr><w:t>标题</w:t></w:r></w:p><w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>条目</w:t></w:r></w:p><w:p><w:r><w:drawing><a:blip r:embed="rId1"/></w:drawing></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image1.png"/></Relationships>"""
        zip(file, mapOf("word/document.xml" to document, "word/_rels/document.xml.rels" to rels), mapOf("word/media/image1.png" to png()))
        val blocks = (OfficeParser.parse(file) as OfficeDocument.Docx).blocks
        val heading = blocks.filterIsInstance<DocxBlock.Paragraph>().first()
        assertTrue(heading.heading); assertTrue(heading.bold)
        assertEquals("宋体", heading.font)
        assertEquals(16f, heading.sizePt)
        assertEquals("标题", heading.text)
        assertTrue(blocks.filterIsInstance<DocxBlock.Paragraph>().any { it.text == "• 条目" })
        assertTrue(blocks.filterIsInstance<DocxBlock.Image>().single().bytes.isNotEmpty())
        assertEquals(listOf(listOf("A1", "B1")), blocks.filterIsInstance<DocxBlock.Table>().single().rows)
    }

    @Test fun csvHandlesQuotesCommasAndNewlinesInChinese() {
        val rows = OfficeParser.parseCsv("名称,说明\n\"苹果, 红\",\"第一行\n第二行\"\n\"带\"\"引号\"\"\",普通")
        assertEquals(listOf("名称", "说明"), rows[0])
        assertEquals("苹果, 红", rows[1][0])
        assertEquals("第一行\n第二行", rows[1][1])
        assertEquals("带\"引号\"", rows[2][0])
    }

    @Test fun pdfImageTextAndLegacyFormatsAreDistinguished() {
        val pdf = File(temp.root, "手册.pdf").apply { writeBytes("%PDF-1.4\n".toByteArray()) }
        assertEquals("手册.pdf", (OfficeParser.parse(pdf) as OfficeDocument.Pdf).fileName)
        val image = File(temp.root, "图.png").apply { writeBytes(png()) }
        assertTrue((OfficeParser.parse(image) as OfficeDocument.Image).bytes.isNotEmpty())
        val text = File(temp.root, "说明.txt").apply { writeText("你好") }
        assertEquals("你好", (OfficeParser.parse(text) as OfficeDocument.Text).source)
        val old = File(temp.root, "旧版.xls").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val unsupported = OfficeParser.parse(old) as OfficeDocument.Unsupported
        assertTrue(unsupported.message.contains("快速预览"))
        assertTrue(unsupported.message.contains("用…打开"))
    }

    @Test fun corruptPptxAndEmptyFilesReturnExplicitReasonsNotCrash() {
        val corrupt = File(temp.root, "坏文件.pptx").apply { writeText("not a zip") }
        val result = OfficeParser.parse(corrupt) as OfficeDocument.Unsupported
        assertTrue(result.message.contains("无法读取或文件已损坏"))
        val empty = File(temp.root, "空.docx").apply { writeText("") }
        assertTrue((OfficeParser.parse(empty) as OfficeDocument.Unsupported).message.contains("文件为空"))
        val missing = OfficeParser.parse(File(temp.root, "不存在.pdf")) as OfficeDocument.Unsupported
        assertTrue(missing.message.contains("文件不存在"))
    }

    @Test fun pptxWithoutSlideSizeStillUsesWidescreenDefaultAndRejectsEmptyArchive() {
        val file = File(temp.root, "无尺寸.pptx")
        val slide = """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="1219200" cy="685800"/></a:xfrm><a:prstGeom prst="ellipse"/><a:solidFill><a:srgbClr val="00FF00"/></a:solidFill></p:spPr></p:sp></p:spTree></p:cSld></p:sld>"""
        zip(file, mapOf("ppt/slides/slide1.xml" to slide))
        val presentation = (OfficeParser.parse(file) as OfficeDocument.Pptx).presentation
        assertEquals(12192000L, presentation.widthEmu)
        val shape = presentation.slides.single().elements.single() as PptxElement.Shape
        assertEquals("ellipse", shape.preset)
        assertEquals(0xFF00FF00.toInt(), shape.fillArgb)
        assertNull(shape.paragraphs.firstOrNull())
    }
}
