package com.deskone.ui.sidebar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.Box

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette

/**
 * 会话选中背景的共享位置表。只记录每个带 key 会话行在侧栏滚动内容里的局部矩形，
 * 选中变化时由外壳用一条 tween 连续移动背景，滚动时局部坐标不变、不产生逐帧写状态。
 */
@Stable
internal class SidebarSelectionTracker {
    private var host: LayoutCoordinates? = null
    private val coordinates = mutableMapOf<String, LayoutCoordinates>()
    val bounds = mutableStateMapOf<String, Rect>()
    val origins = mutableMapOf<String, Rect>()

    fun attachHost(next: LayoutCoordinates) {
        if (host === next) return
        host = next
        // 父节点首次定位晚于子节点时补算一次已上报的行。
        coordinates.keys.toList().forEach { key -> coordinates[key]?.let { compute(key, it) } }
    }

    fun report(key: String, row: LayoutCoordinates) {
        coordinates[key] = row
        compute(key, row)
    }

    fun remove(key: String) {
        coordinates.remove(key)
        bounds.remove(key)?.let { origins[key] = it }
        if (origins.size > 64) origins.remove(origins.keys.first())
    }

    private fun compute(key: String, row: LayoutCoordinates) {
        val parent = host ?: return
        if (!parent.isAttached || !row.isAttached) return
        val rect = parent.localBoundingBoxOf(row, clipBounds = false)
        if (rect.width <= 0f || rect.height <= 0f) {
            bounds.remove(key)
            return
        }
        if (bounds[key] != rect) bounds[key] = rect
    }
}

internal val LocalSidebarSelection = staticCompositionLocalOf<SidebarSelectionTracker?> { null }

/**
 * 侧栏列表外壳：在内容层底部绘制选中背景与创建/落位脉冲，内容层随列表一起滚动。
 * 位置与透明度只在绘制阶段读 Animatable，不触发布局或重组。
 */
@Composable
internal fun SidebarSelectionSurface(
    selectedKey: String?,
    modifier: Modifier = Modifier,
    flashKey: String? = null,
    scroll: androidx.compose.foundation.ScrollState? = null,
    flashNonce: Int = 0,
    corner: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val tracker = remember { SidebarSelectionTracker() }
    val move = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val visible = remember { Animatable(0f) }
    val pulse = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(false) }
    var lastKey by remember { mutableStateOf<String?>(null) }
    val selectedRect = selectedKey?.let { tracker.bounds[it] }
    LaunchedEffect(selectedKey, selectedRect) {
        if (selectedRect == null) {
            visible.snapTo(0f)
            shown = false
        } else if (!shown || visible.value <= 0.01f) {
            move.snapTo(selectedRect)
            visible.animateTo(1f, deskTween(180))
            shown = true
        } else if (lastKey == selectedKey) {
            move.snapTo(selectedRect)
            visible.snapTo(1f)
        } else {
            if (visible.value < 1f) visible.animateTo(1f, deskTween(120))
            // 快速、连续跟随选中迁移，不弹跳，不打断正在进行的移动。
            move.animateTo(selectedRect, deskTween(210))
        }
        lastKey = selectedKey
    }
    val flashRect = flashKey?.let { tracker.bounds[it] }
    LaunchedEffect(flashKey, flashNonce, flashRect != null) {
        if (flashKey != null && flashRect != null) {
            if (scroll != null && scroll.viewportSize > 0) {
                val top = flashRect.top.toInt()
                val margin = 16
                val bottom = minOf(flashRect.bottom.toInt(), top + scroll.viewportSize - margin)
                if (top < scroll.value || bottom > scroll.value + scroll.viewportSize) {
                    scroll.animateScrollTo((top - margin).coerceIn(0, scroll.maxValue), deskTween(230))
                }
            }
            pulse.snapTo(0f)
            pulse.animateTo(1f, deskTween(120))
            pulse.animateTo(0f, deskTween(420))
        }
    }
    Box(modifier.onGloballyPositioned { tracker.attachHost(it) }) {
        Box(
            Modifier.matchParentSize().drawBehind {
                val radius = CornerRadius(corner.toPx(), corner.toPx())
                val alpha = visible.value
                if (alpha > 0.001f) {
                    val r = move.value
                    drawRoundRect(
                        color = palette.accent.copy(alpha = 0.12f * alpha),
                        topLeft = Offset(r.left, r.top),
                        size = r.size,
                        cornerRadius = radius,
                    )
                }
                val flash = pulse.value
                if (flash > 0.001f && flashRect != null && flashRect.width > 0f) {
                    drawRoundRect(
                        color = palette.accent.copy(alpha = 0.10f * flash),
                        topLeft = Offset(flashRect.left, flashRect.top),
                        size = flashRect.size,
                        cornerRadius = radius,
                    )
                    drawRoundRect(
                        color = palette.accent.copy(alpha = 0.45f * flash),
                        topLeft = Offset(flashRect.left, flashRect.top),
                        size = flashRect.size,
                        cornerRadius = radius,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            },
        )
        CompositionLocalProvider(LocalSidebarSelection provides tracker) { content() }
    }
}

/** 登记会话行位置，供 [SidebarSelectionSurface] 连续移动选中背景与落位高亮。 */
internal fun Modifier.sidebarSelectionItem(key: String?): Modifier = composed {
    val tracker = LocalSidebarSelection.current
    if (tracker == null || key == null) return@composed this
    DisposableEffect(tracker, key) { onDispose { tracker.remove(key) } }
    val origin = remember(key) { tracker.bounds[key] ?: tracker.origins[key] }
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { progress.animateTo(1f, deskTween(280)) }
    onGloballyPositioned { tracker.report(key, it) }.graphicsLayer {
        val target = tracker.bounds[key]
        if (origin != null && target != null && progress.value < 1f) {
            translationY = (origin.top - target.top).coerceIn(-96.dp.toPx(), 96.dp.toPx()) * (1f - progress.value)
        }
    }
}

/** 首次进入该 key 时淡入并轻微上移一次，快速、不随流式或重组重播。 */
internal fun Modifier.sidebarEnterOnce(key: Any?, enabled: Boolean = true): Modifier = composed {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key, enabled) {
        if (enabled) progress.animateTo(1f, deskTween(220)) else progress.snapTo(1f)
    }
    graphicsLayer {
        val p = if (enabled) progress.value.coerceIn(0f, 1f) else 1f
        alpha = p
        translationY = (1f - p) * 8.dp.toPx()
    }
}