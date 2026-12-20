package com.deskone.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import com.deskone.theme.DeskType
import kotlinx.coroutines.delay
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.ProvideUiScaleDensity

@Composable
internal fun Modifier.deskPanel(): Modifier {
    // 工作台主窗口统一圆角 20dp；窗口间隙与拖手由 PaneGrid / PaneDivider 负责。
    val shape = RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius)
    val palette = LocalDeskPalette.current
    return clip(shape).background(palette.base).border(1.dp, palette.subtle, shape)
}

@Composable
internal fun Modifier.deskFeedback(source: MutableInteractionSource, selected: Boolean, enabled: Boolean): Modifier {
    val palette = LocalDeskPalette.current
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.95f else 1f, deskTween(if (pressed) 80 else 160), label = "按钮按压")
    val color by animateColorAsState(when {
        selected -> palette.accentSoft
        enabled && hovered -> palette.high
        else -> Color.Transparent
    }, deskTween(if (hovered || selected) 140 else 0), label = "按钮悬停")
    return pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .clip(RoundedCornerShape(9.dp)).background(color)
}

private object HintPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize,
        layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        val gap = anchorBounds.height / 5
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height) below
            else anchorBounds.top - gap - popupContentSize.height
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)), y.coerceAtLeast(0))
    }
}

@Composable
internal fun HoverHint(source: MutableInteractionSource, label: String) {
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    var shown by remember(label) { mutableStateOf(false) }
    LaunchedEffect(label, hovered, pressed) {
        if (hovered && !pressed) {
            delay(480)
            shown = true
        } else shown = false
    }
    val opacity = animateFloatAsState(if (shown) 1f else 0f, deskTween(155), label = "工具提示")
    if (shown || opacity.value > 0f) Popup(popupPositionProvider = HintPosition) {
        // Popup 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        ProvideUiScaleDensity {
            val palette = LocalDeskPalette.current
            WindowGlass(modifier = Modifier.graphicsLayer {
                alpha = opacity.value
                translationY = (1f - opacity.value) * 5.dp.toPx()
            }, shape = RoundedCornerShape(DeskGlassDefaults.MenuRowCornerRadius)) {
                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = palette.textPrimary, fontSize = DeskType.caption)
            }
        }
    }
}
