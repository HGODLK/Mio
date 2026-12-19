package com.deskone.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.deskone.data.browser.ViewportLayout
import com.deskone.theme.LocalDeskPalette
import kotlin.math.roundToInt

/**
 * ACTUAL_SIZE 下渲染区超过卡片时的细滚动条：只在溢出方向显示，拖动滑块平移可见窗口。
 * 仅在 ACTUAL_SIZE 且溢出时覆盖卡片最外侧 8dp，其余区域和模式不遮挡 WebView 事件。
 */
@Composable
internal fun BrowserPanScrollbars(layout: ViewportLayout, onPan: (Float, Float) -> Unit) {
    val transform = layout.transform
    val maxPanX = (transform.renderWidth - transform.displayWidth).coerceAtLeast(0).toFloat()
    val maxPanY = (transform.renderHeight - transform.displayHeight).coerceAtLeast(0).toFloat()
    if (maxPanX <= 0f && maxPanY <= 0f) return
    val palette = LocalDeskPalette.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val totalW = with(density) { maxWidth.toPx() }
        val totalH = with(density) { maxHeight.toPx() }
        if (maxPanX > 0f && totalW > 1f) {
            val trackHeight = 8.dp
            val minThumb = with(density) { 28.dp.toPx() }
            val thumbW = (totalW * (transform.displayWidth / transform.renderWidth.toFloat())).coerceIn(minThumb, totalW)
            val travel = (totalW - thumbW).coerceAtLeast(1f)
            val fraction = (layout.panX / maxPanX).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(trackHeight)
                    .background(palette.strong.copy(alpha = 0.35f))
                    .pointerInput(totalW, thumbW, maxPanX) {
                        detectDragGestures(
                            onDragStart = { position ->
                                val target = ((position.x - thumbW / 2f) / travel).coerceIn(0f, 1f) * maxPanX
                                onPan(target, layout.panY)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val target = ((change.position.x - thumbW / 2f) / travel).coerceIn(0f, 1f) * maxPanX
                                onPan(target, layout.panY)
                            },
                        )
                    },
            ) {
                Box(
                    Modifier
                        .offset { IntOffset((fraction * travel).roundToInt(), 0) }
                        .width(with(density) { thumbW.toDp() })
                        .height(trackHeight)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.textMuted),
                )
            }
        }
        if (maxPanY > 0f && totalH > 1f) {
            val trackWidth = 8.dp
            val minThumb = with(density) { 28.dp.toPx() }
            val thumbH = (totalH * (transform.displayHeight / transform.renderHeight.toFloat())).coerceIn(minThumb, totalH)
            val travel = (totalH - thumbH).coerceAtLeast(1f)
            val fraction = (layout.panY / maxPanY).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .width(trackWidth)
                    .background(palette.strong.copy(alpha = 0.35f))
                    .pointerInput(totalH, thumbH, maxPanY) {
                        detectDragGestures(
                            onDragStart = { position ->
                                val target = ((position.y - thumbH / 2f) / travel).coerceIn(0f, 1f) * maxPanY
                                onPan(layout.panX, target)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val target = ((change.position.y - thumbH / 2f) / travel).coerceIn(0f, 1f) * maxPanY
                                onPan(layout.panX, target)
                            },
                        )
                    },
            ) {
                Box(
                    Modifier
                        .offset { IntOffset(0, (fraction * travel).roundToInt()) }
                        .height(with(density) { thumbH.toDp() })
                        .width(trackWidth)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.textMuted),
                )
            }
        }
    }
}