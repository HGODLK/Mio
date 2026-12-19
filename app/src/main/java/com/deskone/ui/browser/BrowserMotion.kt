package com.deskone.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.deskone.core.model.BrowserLoadState
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import kotlin.math.roundToInt

/**
 * 浏览器轻量动效件：按压反馈、可中断折叠、进度条完成淡出与页面状态过渡。
 * 位移/透明度/缩放全部在 graphicsLayer 里读帧，不参与布局测量；不复制重组件。
 */

/** 工具条、标签、状态按钮共用的按压反馈：按下略缩，松开快速回弹。 */
@Composable
internal fun BrowserPressBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    pressedScale: Float = 0.94f,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = deskTween(if (pressed) 70 else 150),
        label = "浏览器按钮按压",
    )
    Box(
        modifier = modifier
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = role,
                onClick = onClick,
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        content = content,
    )
}

/**
 * 可中断的高度折叠 + 淡入：用于 Agent 接管条与恢复提示，展开/收起都只跑一遍动画，
 * 完全收起后不再测量内容。可见状态中途反复切换时会从当前位置继续，不重播。
 */
@Composable
internal fun BrowserFadeCollapse(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible) {
        val target = if (visible) 1f else 0f
        if (progress.value != target) {
            progress.animateTo(target, deskTween(if (visible) 220 else 170))
        }
    }
    val mounted = remember { derivedStateOf { progress.value > 0f } }
    if (!visible && !mounted.value) return
    Layout(
        content = {
            Box(
                Modifier.graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = -(1f - p) * 6.dp.toPx()
                },
            ) { content() }
        },
        modifier = modifier.clipToBounds(),
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minHeight = 0))
        val height = (placeable.height * progress.value.coerceIn(0f, 1f)).roundToInt()
        layout(placeable.width, height) { placeable.placeRelative(0, 0) }
    }
}

/**
 * 地址栏下方的页面加载进度条：加载中跟随真实进度平滑推进；
 * 加载完成后先补满到 100% 再淡出，同时底部细分隔线淡入，过程不改变布局高度。
 */
@Composable
internal fun BrowserProgressIndicator(
    loadState: BrowserLoadState,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val loading = loadState == BrowserLoadState.LOADING
    val bar = remember { Animatable(if (loading) progress.coerceIn(0f, 1f) else 0f) }
    val fade = remember { Animatable(if (loading) 1f else 0f) }
    LaunchedEffect(loadState) {
        if (loading) {
            // 新一轮加载从当前位置重新推进；先对齐真实进度再淡入，避免上一轮满格残留。
            bar.snapTo(progress.coerceIn(0f, 1f))
            fade.animateTo(1f, deskTween(140))
        } else if (fade.value > 0f) {
            bar.animateTo(1f, deskTween(180))
            fade.animateTo(0f, deskTween(160))
        }
    }
    LaunchedEffect(progress) {
        if (loading) bar.animateTo(progress.coerceIn(0f, 1f), deskTween(180))
    }
    Box(modifier.fillMaxWidth().height(2.dp)) {
        // 底层细分隔线：进度条完全消失后才显现，保持与加载前一致的 1dp 分隔。
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .align(Alignment.Center)
                .graphicsLayer { alpha = (1f - fade.value).coerceIn(0f, 1f) }
                .background(palette.subtle),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .graphicsLayer {
                    alpha = fade.value.coerceIn(0f, 1f)
                    scaleX = bar.value.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                .background(palette.accent),
        )
    }
}

/** 页面空白提示与加载失败卡片的显示类型。 */
internal enum class BrowserOverlayKind { NONE, BLANK, ERROR }

/**
 * 空白提示 / 加载失败卡片之间的淡入淡出过渡：退出时保留上一份内容直到淡出结束，
 * 进入时先完成一帧布局再起步，避免首帧闪出成品；只动画轻量覆盖层，不碰原生 WebView。
 */
@Composable
internal fun BrowserStageOverlay(
    kind: BrowserOverlayKind,
    modifier: Modifier = Modifier,
    content: @Composable (BrowserOverlayKind) -> Unit,
) {
    val progress = remember { Animatable(if (kind == BrowserOverlayKind.NONE) 0f else 1f) }
    var shown by remember { mutableStateOf(kind) }
    LaunchedEffect(kind) {
        if (kind != BrowserOverlayKind.NONE) {
            shown = kind
            if (progress.value < 1f) {
                withFrameNanos { }
                progress.animateTo(1f, deskTween(220))
            }
        } else if (progress.value > 0f) {
            progress.animateTo(0f, deskTween(150))
            shown = BrowserOverlayKind.NONE
        }
    }
    if (shown == BrowserOverlayKind.NONE) return
    Box(
        modifier.graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            alpha = p
            translationY = (1f - p) * 10.dp.toPx()
        },
    ) { content(shown) }
}