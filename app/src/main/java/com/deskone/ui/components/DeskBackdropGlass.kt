package com.deskone.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/**
 * 参考 MusicOne Mio 实现的实时背景采样悬浮毛玻璃：
 * 从后方真实内容图层（backdropLayer）局部采样、1/4 降采样后执行 BlurEffect，
 * 前景文字与控件保持清晰；旧系统的浮窗使用降采样柔化，超出预算后用高不透明度底板。
 *
 * 采样位置在绘制阶段读取：侧栏/弹层做位移、缩放动画时 `onGloballyPositioned` 不会因 graphicsLayer
 * 变换重新触发，必须在每次绘制时按当前坐标重新取表面矩形，才能让模糊内容跟着玻璃一起移动。
 */
@Composable
fun DeskBackdropGlass(
    backdropLayer: GraphicsLayer?,
    backdropBounds: () -> Rect,
    modifier: Modifier = Modifier,
    shape: Shape,
    blurRadius: Dp = DeskGlassDefaults.BlurRadius,
    containerColor: Color,
    fallbackColor: Color,
    border: BorderStroke? = null,
    shadowElevation: Dp = 0.dp,
    priority: Int = 2,
    screenCoordinates: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val blurredLayer = rememberGraphicsLayer()
    var surfaceCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val slotAllowed = backdropLayer != null && rememberBlurSlot(priority)
    val nativeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val hasBackdrop = (nativeBlur || screenCoordinates) && slotAllowed && backdropLayer != null
    // 有实时采样时用不透明底板兜底（模糊层自身铺满）；降级时 Surface 直接画高不透明度底板。
    val surfaceColor = if (hasBackdrop) fallbackColor.copy(alpha = 1f) else fallbackColor

    Box(
        modifier = modifier.onGloballyPositioned { surfaceCoordinates = it },
        propagateMinConstraints = true,
    ) {
        Surface(
            shape = shape,
            color = surfaceColor,
            border = border,
            shadowElevation = shadowElevation,
        ) {
            Box {
                if (hasBackdrop) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .clip(shape)
                            .drawWithCache {
                                val radius = blurRadius.toPx().coerceAtLeast(0f)
                                val inset = ceil(radius * 2).toInt()
                                val sampleScale = if (nativeBlur) .25f else 1f / (radius * .44f).coerceIn(8f, 32f)
                                blurredLayer.compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
                                blurredLayer.renderEffect = if (nativeBlur && radius > 0f) {
                                    BlurEffect(radius * sampleScale, radius * sampleScale, TileMode.Clamp)
                                } else {
                                    null
                                }
                                val sampledSize = IntSize(
                                    ceil((size.width + inset * 2) * sampleScale).toInt().coerceAtLeast(1),
                                    ceil((size.height + inset * 2) * sampleScale).toInt().coerceAtLeast(1),
                                )
                                val sampleDensity = Density(density, fontScale)
                                val sampleDirection = layoutDirection
                                onDrawBehind {
                                    // 绘制阶段读取表面当前矩形：坐标包含正在播放的位移/缩放，不再使用布局阶段的旧值。
                                    val surfaceBounds = surfaceCoordinates?.let { coordinates ->
                                        if (screenCoordinates) coordinates.screenRect() else coordinates.boundsInRoot()
                                    } ?: Rect.Zero
                                    val bounds = backdropBounds()
                                    if (surfaceBounds.width > 0f && bounds.width > 0f && bounds.height > 0f) {
                                        blurredLayer.record(
                                            density = sampleDensity,
                                            layoutDirection = sampleDirection,
                                            size = sampledSize,
                                        ) {
                                            drawRect(fallbackColor.copy(alpha = 1f))
                                            scale(sampleScale, sampleScale, Offset.Zero) {
                                                translate(
                                                    left = inset + bounds.left - surfaceBounds.left,
                                                    top = inset + bounds.top - surfaceBounds.top,
                                                ) {
                                                    drawLayer(backdropLayer)
                                                }
                                            }
                                        }
                                        translate(left = -inset.toFloat(), top = -inset.toFloat()) {
                                            scale(1f / sampleScale, 1f / sampleScale, Offset.Zero) {
                                                if (nativeBlur) drawLayer(blurredLayer)
                                                else drawSoftSamples(blurredLayer)
                                            }
                                        }
                                    }
                                }
                            },
                    )
                }
                // 有实时采样时叠加半透明容器色；降级时只用 Surface 的高不透明度底板，避免叠两层变全不透明。
                if (hasBackdrop) {
                    Box(Modifier.matchParentSize().clip(shape).background(containerColor))
                }
                content()
            }
        }
    }
}
/** 旧系统没有 RenderEffect，在低分辨率纹理上混合邻近像素。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSoftSamples(layer: GraphicsLayer) {
    drawLayer(layer)
    val canvas = drawContext.canvas
    val paint = androidx.compose.ui.graphics.Paint()
    var count = 1
    for (x in -1..1) for (y in -1..1) {
        if (x == 0 && y == 0) continue
        paint.alpha = 1f / (++count)
        canvas.saveLayer(Rect(Offset.Zero, androidx.compose.ui.geometry.Size(layer.size.width.toFloat(), layer.size.height.toFloat())), paint)
        translate(x.toFloat(), y.toFloat()) { drawLayer(layer) }
        canvas.restore()
    }
}
