package com.mio.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.mio.dsh.QuotaWindow
import com.mio.ui.chat.FileReferences
import com.mio.ui.chat.atomicReferenceEdit
import com.mio.ui.components.relevantWindows
import com.mio.ui.office.inDirectory
import org.junit.Assert.*
import org.junit.Test

class MioInteractionsTest {
    @Test fun 选目录只看直属文件() {
        val paths = listOf("x.md", "src/a.md", "src/sub/b.md")
        assertEquals(paths, paths.filter { inDirectory(it, null) })
        assertEquals(listOf("x.md"), paths.filter { inDirectory(it, "") })
        assertEquals(listOf("src/a.md"), paths.filter { inDirectory(it, "src") })
    }

    @Test fun 额度只展示当前池且不补没有的窗口() {
        val weekly = QuotaWindow("Gemini Models", "weekly", 70, 0)
        val short = weekly.copy(name = "5h")
        val other = weekly.copy(group = "Claude and GPT models")
        val rows = listOf(other, weekly, short)
        assertEquals(listOf(short), relevantWindows(rows, "gemini-pro"))
        assertEquals(listOf(other), relevantWindows(rows, "claude"))
        assertEquals(rows, relevantWindows(rows, null))
    }

    @Test fun 引用只显示文件名且退格删除整个路径() {
        val raw = "参考 @\"src/a b.kt\" @README.md"
        val shown = FileReferences(Color.Blue).filter(AnnotatedString(raw))
        val icons = shown.text.getStringAnnotations("file-icon", 0, shown.text.length)
        assertEquals(listOf("src/a b.kt", "README.md"), icons.map { it.item })
        assertFalse(shown.text.text.contains("📄"))
        assertFalse(shown.text.text.contains("src/"))
        assertTrue(shown.text.text.contains("a b.kt"))
        val offset = shown.offsetMapping
        val positions = (0..raw.length).map(offset::originalToTransformed)
        assertEquals(positions.sorted(), positions)
        assertEquals(raw.length, offset.transformedToOriginal(shown.text.length))
        val edited = atomicReferenceEdit(TextFieldValue(raw), TextFieldValue(raw.dropLast(1),TextRange(raw.lastIndex)))
        assertEquals("参考 @\"src/a b.kt\" ", edited.text)
    }
}
