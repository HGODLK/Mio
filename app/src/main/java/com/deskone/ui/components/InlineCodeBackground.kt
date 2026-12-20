package com.deskone.ui.components

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp

/** 按排版后的每一行绘制圆角，不向可复制正文插入空格。 */
internal fun Modifier.inlineCodeBackground(layout: State<TextLayoutResult?>, color: Color) = drawBehind {
    val result = layout.value ?: return@drawBehind
    val text = result.layoutInput.text
    val pad = 2.dp.toPx()
    for (span in text.getStringAnnotations("desk-code", 0, text.length)) {
        if (span.start >= span.end) continue
        for (line in result.getLineForOffset(span.start)..result.getLineForOffset(span.end - 1)) {
            val start = maxOf(span.start, result.getLineStart(line))
            val end = minOf(span.end, result.getLineEnd(line, visibleEnd = true))
            if (start >= end) continue
            // 选区路径可能延伸到行尾。只取本行字符实际占用的范围。
            val first = result.getBoundingBox(start)
            val last = result.getBoundingBox(end - 1)
            val left = minOf(first.left, last.left)
            val right = maxOf(first.right, last.right)
            val height = minOf(first.height, result.getLineBottom(line) - result.getLineTop(line) - pad)
            if (height <= 0f || right <= left) continue
            drawRoundRect(color, Offset(left - pad, first.center.y - height / 2),
                Size(right - left + 2 * pad, height), CornerRadius(4.dp.toPx()))
        }
    }
}
