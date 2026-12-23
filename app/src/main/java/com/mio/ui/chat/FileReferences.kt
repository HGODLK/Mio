package com.mio.ui.chat

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.fileSymbolBitmap
import com.mio.ui.components.symbolKey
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
                val inner = it.value.drop(1).trim('"')
                val quoted = com.mio.ui.quote.quoteLabel(inner)
                val name = quoted ?: inner.substringAfterLast('/')
                // 全角空位与文件名绑定，绘制位置跟随文本排版、换行和滚动。
                append("\u3000\u2060\u00a0")
                addStringAnnotation("file-icon", quoted?.substringBefore(':') ?: inner, start, start + 1)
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

@Composable
internal fun referenceIcons(layout: State<TextLayoutResult?>, drop: State<Int?>): Modifier {
    val caret = LocalDeskPalette.current.accent
    val dark = LocalDeskPalette.current.base.luminance() < .4f
    val cache = remember(dark) { android.util.LruCache<Pair<String, Int>, androidx.compose.ui.graphics.ImageBitmap>(32) }
    return Modifier.drawWithCache {
        val result = layout.value
        val text = result?.layoutInput?.text
        val icons = if (result == null || text == null) emptyList() else
            text.getStringAnnotations("file-icon", 0, text.length).map { tag ->
                val slot = result.getBoundingBox(tag.start)
                val size = minOf(slot.width, slot.height, 18.dp.toPx()).toInt().coerceAtLeast(1)
                val key = symbolKey(tag.item) to size
                val image = cache.get(key) ?: fileSymbolBitmap(key.first, size, dark).also { cache.put(key, it) }
                image to (slot.center - Offset(size / 2f, size / 2f))
            }
        onDrawWithContent {
            drawContent()
            icons.forEach { (image, origin) -> drawImage(image, origin) }
            // 拖动引用时标出将要插入的位置。
            drop.value?.takeIf { result != null && it <= result.layoutInput.text.length }?.let {
                val line = checkNotNull(result).getCursorRect(it)
                drawRoundRect(caret, Offset(line.left - 1.dp.toPx(), line.top), androidx.compose.ui.geometry.Size(2.5.dp.toPx(), line.height), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
            }
        }
    }
}
