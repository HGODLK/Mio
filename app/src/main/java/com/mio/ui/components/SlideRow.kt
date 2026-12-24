package com.mio.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import kotlin.math.roundToInt

/** 让 [left, right] 完整可见所需的滚动位置；两侧多留 [edge]，露出相邻项。已完整可见时返回 null。 */
internal fun slideTarget(left: Int, right: Int, offset: Int, viewport: Int, edge: Int, max: Int): Int? {
    if (viewport <= 0) return null
    val target = when {
        // 比可视区还宽时优先露出开头。
        left - edge < offset || right - left + edge * 2 > viewport -> left - edge
        right + edge > offset + viewport -> right + edge - viewport
        else -> return null
    }.coerceIn(0, max)
    return target.takeIf { it != offset }
}

/** 单行按钮栏：放不下时左右滑动，边缘渐隐表示后面还有内容。 */
@Composable
internal fun SlideRow(
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    spacing: Dp = 6.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            // 渐隐强度随剩余可滚动距离连续变化，只在绘制阶段读取滚动位置。
            val edge = 22.dp.toPx().coerceAtMost(size.width / 2)
            val before = (scroll.value / edge).coerceIn(0f, 1f)
            val after = ((scroll.maxValue - scroll.value) / edge).coerceIn(0f, 1f)
            if (before > 0f) drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - before), Color.Black), 0f, edge),
                size = Size(edge, size.height), blendMode = BlendMode.DstIn)
            if (after > 0f) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - after)), size.width - edge, size.width),
                topLeft = Offset(size.width - edge, 0f), size = Size(edge, size.height), blendMode = BlendMode.DstIn)
        }.horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

/** 当前项始终滑到完整可见；放在会产生位移的修饰符之前。 */
@Composable
internal fun Modifier.keepVisible(selected: Boolean, scroll: ScrollState): Modifier {
    var span by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val edge = with(LocalDensity.current) { 28.dp.roundToPx() }
    LaunchedEffect(selected, span, scroll.viewportSize) {
        val (left, right) = span?.takeIf { selected } ?: return@LaunchedEffect
        slideTarget(left, right, scroll.value, scroll.viewportSize, edge, scroll.maxValue)?.let { scroll.animateScrollTo(it, deskTween(240)) }
    }
    return onPlaced { val left = it.positionInParent().x.roundToInt(); span = left to left + it.size.width }
}
