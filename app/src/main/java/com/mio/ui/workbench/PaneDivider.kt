package com.mio.ui.workbench

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mio.motion.DeskEase
import com.mio.state.PaneDividerAxis
import com.mio.state.SplitLimits
import com.mio.state.resolveSplitDrag
import com.mio.state.snapTargetOf
import com.mio.theme.LocalDeskPalette
import kotlin.math.abs

/**
 * 第五章窗口分隔线拖手的外观、颜色与动效参数。
 * 拖手沿分隔线居中放置：左右窗之间的竖向分隔竖放，上下窗之间的横向分隔旋转 90°。
 */
object PaneDividerDefaults {
    /** 窗口间隙（与 PaneLayout.PANE_GAP_DP 一致）。 */
    val Gap: Dp = 10.dp
    val Thickness: Dp = 4.dp
    val Length: Dp = 36.dp
    val HoverThickness: Dp = 5.dp
    val HoverLength: Dp = 48.dp
    val DragThickness: Dp = 6.dp
    val DragLength: Dp = 56.dp
    val CornerRadius: Dp = 99.dp
    /** 鼠标命中厚度 10dp；触控命中厚度 20dp（命中长度为拖手最大长度 56dp）。 */
    val MouseHit: Dp = 10.dp
    val TouchHit: Dp = 20.dp

    // 动画时长（毫秒），统一无弹跳缓动。
    const val HoverEnterMillis = 140
    const val HoverExitMillis = 160
    const val PressMillis = 90
    const val ReleaseMillis = 180

    // 浅色：默认 #C8CED8 / 悬停 #929DAE / 拖动 #536987
    val LightDefault: Color = Color(0xFFC8CED8)
    val LightHover: Color = Color(0xFF929DAE)
    val LightDrag: Color = Color(0xFF536987)

    // 深色：默认 #454B55 / 悬停 #778294 / 拖动 #A3B8D4
    val DarkDefault: Color = Color(0xFF454B55)
    val DarkHover: Color = Color(0xFF778294)
    val DarkDrag: Color = Color(0xFFA3B8D4)

    fun defaultColor(light: Boolean): Color = if (light) LightDefault else DarkDefault
    fun hoverColor(light: Boolean): Color = if (light) LightHover else DarkHover
    fun dragColor(light: Boolean): Color = if (light) LightDrag else DarkDrag
}

private fun lerpDp(start: Dp, stop: Dp, fraction: Float): Dp = start + (stop - start) * fraction

private fun PaneDividerAxis.crossOf(position: Offset): Float =
    if (this == PaneDividerAxis.VERTICAL) position.x else position.y

private fun PaneDividerAxis.alongOf(position: Offset): Float =
    if (this == PaneDividerAxis.VERTICAL) position.y else position.x

/**
 * 窗口分隔拖手：
 * - 悬停放大/变色并切换对应方向的调整尺寸光标（左右分割用水平光标，上下分割用垂直光标）；
 * - 按住拖动实时回调 [onDrag]（不播放 190ms 尺寸动画），抬手回调 [onDragEnd] 保存比例；
 * - 双击回调 [onReset] 恢复 50:50；
 * - 鼠标命中厚度 10dp、触控命中厚度 20dp，长度都覆盖拖手最大长度。
 */
@Composable
internal fun PaneDivider(
    axis: PaneDividerAxis,
    centerX: Dp,
    centerY: Dp,
    usable: Float,
    limits: SplitLimits,
    ratio: Float,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val light = palette.base.luminance() > 0.5f
    var hovered by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }

    // 悬停进入 140ms、退出 160ms；按下 90ms、松开 180ms。两段进度叠加，全部用无弹跳缓动。
    val hoverProgress by animateFloatAsState(
        targetValue = if (hovered && !dragging) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (hovered && !dragging) PaneDividerDefaults.HoverEnterMillis else PaneDividerDefaults.HoverExitMillis,
            easing = DeskEase,
        ),
        label = "拖手悬停",
    )
    val dragProgress by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (dragging) PaneDividerDefaults.PressMillis else PaneDividerDefaults.ReleaseMillis,
            easing = DeskEase,
        ),
        label = "拖手按压",
    )
    val thickness = lerpDp(
        lerpDp(PaneDividerDefaults.Thickness, PaneDividerDefaults.HoverThickness, hoverProgress),
        PaneDividerDefaults.DragThickness,
        dragProgress,
    )
    val length = lerpDp(
        lerpDp(PaneDividerDefaults.Length, PaneDividerDefaults.HoverLength, hoverProgress),
        PaneDividerDefaults.DragLength,
        dragProgress,
    )
    val pillColor = lerpColor(
        lerpColor(PaneDividerDefaults.defaultColor(light), PaneDividerDefaults.hoverColor(light), hoverProgress),
        PaneDividerDefaults.dragColor(light),
        dragProgress,
    )

    val vertical = axis == PaneDividerAxis.VERTICAL
    // 命中盒：跨分隔线方向取触控命中 20dp（鼠标在指针处理里再收紧到 10dp），沿分隔线方向取最大拖手长度 56dp。
    val hitWidth = if (vertical) PaneDividerDefaults.TouchHit else PaneDividerDefaults.DragLength
    val hitHeight = if (vertical) PaneDividerDefaults.DragLength else PaneDividerDefaults.TouchHit
    val pillWidth = if (vertical) thickness else length
    val pillHeight = if (vertical) length else thickness

    val ratioState = rememberUpdatedState(ratio)
    val usableState = rememberUpdatedState(usable)
    val limitsState = rememberUpdatedState(limits)
    val onDragStartState = rememberUpdatedState(onDragStart)
    val onDragState = rememberUpdatedState(onDrag)
    val onDragEndState = rememberUpdatedState(onDragEnd)
    val onResetState = rememberUpdatedState(onReset)

    val resizeIcon = remember(vertical) {
        PointerIcon(
            if (vertical) android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
            else android.view.PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW,
        )
    }

    Box(
        modifier = Modifier
            .offset {
                IntOffset(
                    (centerX - hitWidth / 2).roundToPx(),
                    (centerY - hitHeight / 2).roundToPx(),
                )
            }
            .size(hitWidth, hitHeight)
            .zIndex(1f)
            .pointerHoverIcon(if (hovered) resizeIcon else PointerIcon.Default)
            .pointerInput(axis) {
                val mouseHalfPx = PaneDividerDefaults.MouseHit.toPx() / 2f
                val touchCrossPx = PaneDividerDefaults.TouchHit.toPx()
                val touchSlop = viewConfiguration.touchSlop
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                awaitPointerEventScope {
                    var lastTapUptime = 0L
                    var lastTapAlong = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                if (!dragging) {
                                    val mouse = event.changes.firstOrNull { it.type == PointerType.Mouse }
                                    if (mouse != null) {
                                        val inBand = abs(axis.crossOf(mouse.position) - touchCrossPx / 2f) <= mouseHalfPx
                                        if (hovered != inBand) hovered = inBand
                                    }
                                }
                            }
                            PointerEventType.Exit -> if (!dragging && hovered) hovered = false
                            PointerEventType.Press -> {
                                if (dragging) continue
                                val down = event.changes.firstOrNull { !it.previousPressed && it.pressed } ?: continue
                                val isMouse = down.type == PointerType.Mouse
                                if (isMouse && !event.buttons.isPrimaryPressed) continue
                                val cross = axis.crossOf(down.position)
                                // 鼠标只认跨分隔线 10dp 的中心带；触控可用满 20dp 命中盒。
                                if (isMouse && abs(cross - touchCrossPx / 2f) > mouseHalfPx) continue
                                down.consume()
                                hovered = true
                                val startRatio = ratioState.value
                                var activeSnap = snapTargetOf(startRatio)
                                var draggingNow = false
                                var lastRatio = startRatio
                                var travel = 0f
                                var releasedNormally = false
                                while (true) {
                                    val next = awaitPointerEvent(PointerEventPass.Main)
                                    val change = next.changes.firstOrNull { it.id == down.id } ?: break
                                    val released = change.previousPressed && !change.pressed
                                    if (released || !change.pressed) { releasedNormally = released && next.type == PointerEventType.Release; break }
                                    travel += axis.crossOf(change.position - change.previousPosition)
                                    if (!draggingNow && abs(travel) > touchSlop) {
                                        draggingNow = true
                                        dragging = true
                                        onDragStartState.value()
                                    }
                                    if (draggingNow) {
                                        change.consume()
                                        val deltaDp = travel / density
                                        val usableNow = usableState.value
                                        val raw = startRatio + if (usableNow > 0f) deltaDp / usableNow else 0f
                                        val resolved = resolveSplitDrag(raw, usableNow, activeSnap, limitsState.value)
                                        activeSnap = resolved.snapTarget
                                        lastRatio = resolved.ratio
                                        onDragState.value(resolved.ratio, raw)
                                    }
                                }
                                if (draggingNow) {
                                    dragging = false
                                    if (!releasedNormally) onDragState.value(startRatio, startRatio)
                                    onDragEndState.value(if (releasedNormally) lastRatio else startRatio)
                                } else {
                                    // 轻点：双击回到 50:50。
                                    val now = down.uptimeMillis
                                    val withinDoubleTap = lastTapUptime != 0L &&
                                        now - lastTapUptime in 0..doubleTapTimeout &&
                                        abs(axis.alongOf(down.position) - lastTapAlong) <= touchSlop * 2f
                                    if (withinDoubleTap) {
                                        lastTapUptime = 0L
                                        onResetState.value()
                                    } else {
                                        lastTapUptime = now
                                        lastTapAlong = axis.alongOf(down.position)
                                    }
                                }
                                hovered = if (isMouse) abs(cross - touchCrossPx / 2f) <= mouseHalfPx else false
                            }
                            else -> Unit
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(pillWidth, pillHeight)
                .clip(RoundedCornerShape(PaneDividerDefaults.CornerRadius))
                .background(pillColor),
        )
    }
}