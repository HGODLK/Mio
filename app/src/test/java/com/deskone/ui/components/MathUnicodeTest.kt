package com.deskone.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MathUnicodeTest {
    @Test fun formatsCommonLatexToSelectableUnicode() {
        assertEquals("E=mc²", MathUnicode.format("E=mc^2"))
        assertEquals("x₁ + α", MathUnicode.format("x_1 + \\alpha"))
        assertEquals("(a+b)/c", MathUnicode.format("\\frac{a+b}{c}"))
        assertEquals("√(x)", MathUnicode.format("\\sqrt{x}"))
    }

    @Test fun unknownCommandsNeverExecuteAndRemainText() {
        assertEquals("unknown", MathUnicode.format("\\unknown"))
        assertEquals("", MathUnicode.format(""))
    }
}
