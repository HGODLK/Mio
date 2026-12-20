package com.deskone.ui.office

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import kotlin.math.abs

/** 只在选择变化时动画，滚动时直接读取当前可见行坐标。 */
@Composable
internal fun Modifier.officeSelection(list: LazyListState, selected: Int): Modifier {
    val palette = LocalDeskPalette.current
    val position = remember(list) { Animatable(selected.toFloat()) }
    LaunchedEffect(list, selected) {
        val visible = list.layoutInfo.visibleItemsInfo
        val from = position.value
        if (selected < 0 || from < 0f || visible.none { it.index == selected } ||
            visible.none { abs(it.index - from) < 1f }) {
            position.snapTo(selected.toFloat())
        } else {
            position.animateTo(selected.toFloat(), deskTween(210))
        }
    }
    return clipToBounds().drawBehind {
        if (selected < 0) return@drawBehind
        val index = position.value
        val rows = list.layoutInfo.visibleItemsInfo
        val first = rows.firstOrNull { it.index == index.toInt() } ?: return@drawBehind
        val next = rows.firstOrNull { it.index == first.index + 1 }
        val fraction = index - first.index
        val top = first.offset + fraction * ((next?.offset ?: (first.offset + first.size)) - first.offset)
        val height = first.size + fraction * ((next?.size ?: first.size) - first.size)
        val inset = 1.dp.toPx()
        drawRoundRect(palette.accentSoft, Offset(0f, top + inset),
            Size(size.width, (height - 2 * inset).coerceAtLeast(0f)), CornerRadius(9.dp.toPx()))
        val barHeight = minOf(24.dp.toPx(), height * .58f)
        drawRoundRect(palette.accent, Offset(2.dp.toPx(), top + (height - barHeight) / 2),
            Size(3.dp.toPx(), barHeight), CornerRadius(1.5.dp.toPx()))
    }
}

