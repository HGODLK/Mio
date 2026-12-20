package com.deskone.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal fun TextFieldValue.insertLineBreak(): TextFieldValue {
    val start = selection.min
    return TextFieldValue(text.replaceRange(start, selection.max, "\n"), TextRange(start + 1))
}
