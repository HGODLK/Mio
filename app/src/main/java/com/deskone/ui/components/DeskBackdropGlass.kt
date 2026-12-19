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
 * 前景文字与控件保持清晰；API 26–30 或模糊预算已满时平滑退化为纯色底板。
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
    var surfaceBounds by remember { mutableStateOf(Rect.Zero) }
    val slotAllowed = rememberBlurSlot(priority)
    val hasBackdrop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        slotAllowed &&
        backdropLayer != null
    val resolvedTint = if (hasBackdrop) containerColor else fallbackColor

    Box(
        modifier = modifier.onGloballyPositioned { surfaceBounds = if (screenCoordinates) it.screenRect() else it.boundsInRoot() },
        propagateMinConstraints = true,
    ) {
        Surface(
            shape = shape,
            color = fallbackColor,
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
                                val sampleScale = 1f / 4f
                                blurredLayer.renderEffect = if (radius > 0f) {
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
                                    // 分栏动画只改变采样位置，绘制阶段读取坐标，避免逐帧重组整个输入框。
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
                                                drawLayer(blurredLayer)
                                            }
                                        }
                                    }
                                }
                            },
                    )
                }
                Box(Modifier.matchParentSize().clip(shape).background(resolvedTint))
                content()
            }
        }
    }
}
