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
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun Modifier.deskPanel(): Modifier {
    val shape = RoundedCornerShape(18.dp)
    val palette = LocalDeskPalette.current
    return clip(shape).background(palette.base).border(1.dp, palette.subtle, shape)
}

@Composable
internal fun Modifier.deskFeedback(source: MutableInteractionSource, selected: Boolean, enabled: Boolean): Modifier {
    val palette = LocalDeskPalette.current
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.92f else 1f, deskTween(if (pressed) 80 else 160), label = "按钮按压")
    val color by animateColorAsState(when {
        selected -> palette.accentSoft
        enabled && hovered -> palette.high
        else -> Color.Transparent
    }, deskTween(140), label = "按钮悬停")
    return pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .clip(RoundedCornerShape(9.dp)).background(color)
}
