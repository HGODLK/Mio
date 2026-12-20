package com.mio.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDecoration

private val reference = Regex("""(?<!\S)@(?:"[^"\n]+"|[^\s@"]+)(?=\s|$)""")

internal fun atomicReferenceEdit(old: TextFieldValue, next: TextFieldValue): TextFieldValue {
    val count = old.text.length - next.text.length
    if (count <= 0 || !next.selection.collapsed) return next
    var left = next.selection.start
    var right = left + count
    if (right > old.text.length || old.text.removeRange(left, right) != next.text) return next
    reference.findAll(old.text).forEach {
        if (it.range.first < right && it.range.last >= left) {
            left = minOf(left, it.range.first)
            right = maxOf(right, it.range.last + 1)
        }
    }
    return TextFieldValue(old.text.removeRange(left, right), TextRange(left))
}

// 只变换显示，剪贴板和发送仍使用原始路径。光标始终落在引用的两端。
internal class FileReferences(private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val spans = reference.findAll(text.text).toList()
        if (spans.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val forward = IntArray(text.length + 1)
        val back = mutableListOf(0)
        val result = buildAnnotatedString {
            var pos = 0
            fun plain(end: Int) {
                while (pos < end) {
                    append(text[pos++])
                    forward[pos] = length
                    back.add(pos)
                }
            }
            spans.forEach {
                plain(it.range.first)
                val start = length
                val end = it.range.last + 1
                val name = it.value.drop(1).trim('"').substringAfterLast('/')
                append("📄 ")
                withStyle(SpanStyle(color = color, textDecoration = TextDecoration.Underline)) { append(name) }
                for (i in start + 1..length) back.add(if (i - start < length - i) pos else end)
                for (i in pos + 1..end) forward[i] = if (i - pos < end - i) start else length
                pos = end
            }
            plain(text.length)
        }
        return TransformedText(result, object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = forward[offset]
            override fun transformedToOriginal(offset: Int) = back[offset]
        })
    }
}
