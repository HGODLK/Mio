package com.deskone.ui.office

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

internal fun officeFont(name: String?): FontFamily {
    val font = name.orEmpty().lowercase()
    return when {
        "mono" in font || "consolas" in font || "courier" in font -> FontFamily.Monospace
        "sans" in font -> FontFamily.SansSerif
        listOf("serif", "times", "georgia", "cambria", "宋", "明朝", "simsun").any { it in font } -> FontFamily.Serif
        "楷" in font || "script" in font -> FontFamily.Cursive
        else -> com.deskone.theme.SarasaUi
    }
}

@Composable
internal fun Modifier.slideEntrance(order: Int): Modifier {
    if (order < 0) return this
    val progress = remember(order) { Animatable(0f) }
    LaunchedEffect(order) { progress.animateTo(1f, tween(330, order.coerceAtMost(20) * 170)) }
    return graphicsLayer {
        alpha = progress.value
        translationY = 16.dp.toPx() * (1f - progress.value)
    }
}
