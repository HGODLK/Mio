package com.deskone.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.dp
import com.deskone.theme.LocalDeskPalette

private class Scene(val layer: GraphicsLayer) {
    var bounds by mutableStateOf(Rect.Zero)
}
private val LocalScene = staticCompositionLocalOf<Scene?> { null }

internal fun LayoutCoordinates.screenRect() = Rect(positionOnScreen(), Size(size.width.toFloat(),size.height.toFloat()))

/** 只录制窗口下方内容，弹层在采样区域以外绘制，避免递归采样。 */
@Composable
internal fun WindowScene(modifier: Modifier, body: @Composable BoxScope.() -> Unit, overlays: @Composable BoxScope.() -> Unit) {
    val layer = rememberGraphicsLayer()
    val scene = remember(layer) { Scene(layer) }
    CompositionLocalProvider(LocalScene provides scene) {
        Box(modifier) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { scene.bounds = it.screenRect() }.drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }, content = body)
            overlays()
        }
    }
}

@Composable
internal fun WindowGlass(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    priority: Int = 18,
    content: @Composable BoxScope.() -> Unit
) {
    val scene = LocalScene.current
    val palette = LocalDeskPalette.current
    val light = palette.base.luminance() > .5f
    DeskBackdropGlass(scene?.layer, { scene?.bounds ?: Rect.Zero },modifier,shape,
        blurRadius = 28.dp, containerColor = palette.base.copy(alpha = if (light) .78f else .74f),
        fallbackColor = palette.container, border = BorderStroke(1.dp,palette.textPrimary.copy(alpha=.12f)),
        priority = priority, screenCoordinates = true, content = content)
}

@Composable
internal fun GlassPrompt(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    DeskModalDialog(onDismissRequest, Modifier.widthIn(max = 440.dp).fillMaxWidth(.94f)) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides LocalDeskPalette.current.textPrimary) {
            androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.MaterialTheme.typography.titleMedium) { title() }
            Box(Modifier.weight(1f, fill = false)) { text() }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                dismissButton()
                Spacer(Modifier.width(8.dp))
                confirmButton()
            }
        }
    }
}
