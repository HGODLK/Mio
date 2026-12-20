package com.deskone.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerEditingTest {
    @Test fun 换行保留光标两侧文字并替换反向选区() {
        val text = TextFieldValue("先写再发", TextRange(2))
        assertEquals(TextFieldValue("先写\n再发", TextRange(3)), text.insertLineBreak())
        assertEquals(TextFieldValue("先\n发", TextRange(2)), text.copy(selection = TextRange(3, 1)).insertLineBreak())
        assertEquals(TextFieldValue("\n", TextRange(1)), TextFieldValue().insertLineBreak())
    }
}
