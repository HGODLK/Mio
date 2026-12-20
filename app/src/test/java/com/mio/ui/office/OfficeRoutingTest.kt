package com.mio.ui.office

import com.mio.data.workspace.CsvReader
import com.mio.data.workspace.OfficeFileTypes
import com.mio.state.supportsCollabora
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class OfficeRoutingTest {
    @Test fun lockFilesNeverOpenAsDocuments() {
        assertFalse(OfficeFileTypes.isListed("项目/~\$报告.pptx"))
        assertFalse(OfficeFileTypes.isListed("~\$test.xlsx"))
        assertTrue(OfficeFileTypes.isListed("项目/报告.pptx"))
        assertTrue(supportsCollabora("演示.pptx"))
        assertFalse(supportsCollabora("数据.CSV"))
        assertFalse(supportsCollabora("data.tsv"))
    }

    @Test fun csvSupportsBomChineseDelimitersAndPaging() {
        val file = File.createTempFile("sheet", ".csv")
        try {
            file.writeText("\uFEFF名称;说明\r\n咖啡;\"第一行\n第二行\"\r\n")
            assertEquals(listOf("咖啡", "第一行\n第二行"), CsvReader.page(file, 0).rows[1])
            file.writeText("产品,销量\n" + (1..502).joinToString("\n") { "咖啡,$it" }, charset("GB18030"))
            assertTrue(CsvReader.page(file, 0).more)
            assertEquals(listOf("咖啡", "500"), CsvReader.page(file, 1).rows.first())
            assertFalse(CsvReader.page(file, 1).more)
        } finally { file.delete() }
    }
}
