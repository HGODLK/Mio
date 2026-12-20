package com.deskone.ui.office

import org.junit.Assert.*
import org.junit.Test

class PlainDocumentTest {
    @Test fun 多段文档保留空行和长行() {
        val source = "标题\n" + "内容\n\n".repeat(4000) + "长行".repeat(5000) + "\n"
        val chunks = textPages(source)
        assertTrue(chunks.size > 2)
        assertEquals(source, chunks.joinToString("\n"))
        assertEquals(listOf("短文"), textPages("短文"))
    }
}
