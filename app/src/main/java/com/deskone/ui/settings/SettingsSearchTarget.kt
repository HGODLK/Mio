package com.deskone.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette

// 每次选择搜索结果只定位一次，返回此前访问的分类时保留手动滚动位置。
internal class SettingsSearchTarget {
    var id by mutableStateOf<String?>(null)
}

internal val LocalSettingsSearchTarget = compositionLocalOf<SettingsSearchTarget?> { null }

/**
 * 搜索命中定位：滚动到目标并叠一层强调色脉冲高亮。
 * 脉冲通过 drawBehind 读动画值，不触发每帧重组；定位完成后才释放目标，避免提前取消高亮动画。
 */
@Composable
internal fun Modifier.searchTarget(id: String): Modifier {
    val target = LocalSettingsSearchTarget.current ?: return this
    val palette = LocalDeskPalette.current
    val requester = remember { BringIntoViewRequester() }
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(target.id, id) {
        if (target.id != id) return@LaunchedEffect
        withFrameNanos { }
        runCatching { requester.bringIntoView() }
        pulse.snapTo(1f)
        try {
            pulse.animateTo(0f, deskTween(920))
        } finally {
            if (target.id == id) target.id = null
        }
    }
    return bringIntoViewRequester(requester).drawBehind {
        val alpha = pulse.value
        if (alpha > 0f) {
            val radius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
            drawRoundRect(
                color = palette.accent.copy(alpha = 0.16f * alpha),
                cornerRadius = radius,
            )
            drawRoundRect(
                color = palette.accent.copy(alpha = 0.46f * alpha),
                cornerRadius = radius,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}