package com.deskone.data.workspace

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 生成可直接编辑、预览并纳入本地 Git 的真实示例工作区。 */
object SampleWorkspaceFactory {
    fun populateDemo(root: File) {
        root.mkdirs()
        write(root, "README.md", """
            # DeskOne 示例工作区

            这是应用私有目录中的真实工作区。代码、Markdown、CSV、XLSX 与 DOCX 均由 DeskOne 本地读写。

            ## 验证建议

            - 在代码 Tab 修改并保存文件，观察 Git 变更树刷新。
            - 在 Office Tab 打开表格与汇报文档。
            - 在终端执行 `pwd`、`ls` 或 `cat README.md`。
        """.trimIndent())
        write(root, "src/DeskMotion.kt", """
            package demo.motion

            import androidx.compose.animation.core.CubicBezierEasing
            import androidx.compose.animation.core.spring

            // 与 MusicOne 对齐的声明式动效参数
            val deskEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

            fun deskSpringSpec() = spring<Float>(
                dampingRatio = 1f,
                stiffness = 240f,
                visibilityThreshold = 0.05f,
            )
        """.trimIndent())
        write(root, "src/CdpBridge.kt", """
            package demo.runtime

            // 逻辑示例：System WebView 的调试 socket 由宿主转发到回环端口。
            data class CdpEndpoint(val socketName: String, val loopback: String = "127.0.0.1:9222")

            fun localEndpoint(pid: Int) = CdpEndpoint("webview_devtools_remote_" + pid)
        """.trimIndent())
        write(root, "Q4营收.csv", """
            季度,产品线,营收(万元),同比增长
            Q1,DeskOne 订阅,128,18%
            Q2,DeskOne 订阅,164,24%
            Q3,DeskOne 订阅,201,31%
            Q4,DeskOne 订阅,248,42%
        """.trimIndent() + "\n")
        writeBytes(root, "Q4架构汇报.docx", buildDocx())
        writeBytes(root, "Q4预算.xlsx", buildXlsx())
    }

    fun populateScratchpad(root: File) {
        root.mkdirs()
        write(root, "README.md", """
            # 草稿纸

            这是独立的本地 Git 工作区，适合新建临时对话与快速验证文件写入。
        """.trimIndent())
    }

    fun applyDemoEdits(root: File) {
        val readme = File(root, "README.md")
        if (readme.isFile) {
            val current = readme.readText()
            val marker = "> 当前存在两处未提交修改，用于演示双节点 Git 变更树。"
            if (marker !in current) readme.writeText("${current.trimEnd()}\n\n$marker\n")
        }
        val motion = File(root, "src/DeskMotion.kt")
        if (motion.isFile) {
            val current = motion.readText()
            if ("visibilityThreshold = 0.05f" in current) {
                motion.writeText(current.replace("visibilityThreshold = 0.05f", "visibilityThreshold = 0.05f // 高密度屏幕收敛阈值"))
            }
        }
    }

    private fun write(root: File, relative: String, content: String) {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeText(content.trimStart())
    }

    private fun writeBytes(root: File, relative: String, content: ByteArray?) {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(checkNotNull(content) { "Office 示例生成失败：$relative" })
    }

    private fun buildDocx(): ByteArray = zipOf(
        "[Content_Types].xml" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
            </Types>
        """.trimIndent(),
        "_rels/.rels" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent(),
        "word/_rels/document.xml.rels" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent(),
        "word/styles.xml" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/></w:style>
              <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/></w:style>
            </w:styles>
        """.trimIndent(),
        "word/document.xml" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:pPr><w:pStyle w:val="Title"/></w:pPr><w:r><w:t>DeskOne Q4 架构汇报</w:t></w:r></w:p>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>建设目标</w:t></w:r></w:p>
                <w:p><w:r><w:t>以单一 System WebView 为渲染核，在平板桌面工作台内整合对话、代码、浏览器与 Office 预览。</w:t></w:r></w:p>
                <w:tbl>
                  <w:tr><w:tc><w:p><w:r><w:t>模块</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>方案</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>内存水位</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>外壳 UI</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Kotlin + Compose</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>约 180 MB</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>引擎底座</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>DirectLaunch 预留</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>按需启动</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>内置浏览器</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>唯一 System WebView</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>约 350 MB</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl>
                <w:sectPr/>
              </w:body>
            </w:document>
        """.trimIndent(),
    )

    private fun buildXlsx(): ByteArray = zipOf(
        "[Content_Types].xml" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            </Types>
        """.trimIndent(),
        "_rels/.rels" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>
        """.trimIndent(),
        "xl/workbook.xml" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="预算" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent(),
        "xl/_rels/workbook.xml.rels" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent(),
        "xl/worksheets/sheet1.xml" to """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1"><c r="A1" t="inlineStr"><is><t>季度</t></is></c><c r="B1" t="inlineStr"><is><t>营收(万元)</t></is></c><c r="C1" t="inlineStr"><is><t>研发预算(万元)</t></is></c></row>
                <row r="2"><c r="A2" t="inlineStr"><is><t>Q1</t></is></c><c r="B2"><v>128</v></c><c r="C2"><v>76</v></c></row>
                <row r="3"><c r="A3" t="inlineStr"><is><t>Q2</t></is></c><c r="B3"><v>164</v></c><c r="C3"><v>88</v></c></row>
                <row r="4"><c r="A4" t="inlineStr"><is><t>Q3</t></is></c><c r="B4"><v>201</v></c><c r="C4"><v>95</v></c></row>
                <row r="5"><c r="A5" t="inlineStr"><is><t>Q4</t></is></c><c r="B5"><v>248</v></c><c r="C5"><v>112</v></c></row>
              </sheetData>
            </worksheet>
        """.trimIndent(),
    )

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}