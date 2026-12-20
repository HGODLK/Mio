package com.deskone.ui.chat

import androidx.compose.animation.core.Animatable
import com.deskone.motion.DeskEase
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/*
 * 对话阶段与块级动效：参考 MusicOne 的节奏（CubicBezierEasing(.2f, 0f, 0f, 1f)），
 * 新阶段 / 新块首次入场淡入 + 位移，同一块流式增量不重播；折叠收起约 180ms 淡出并收高。
 */

/** 对话入场与状态过渡统一使用的缓动：起步快、落位稳，不回弹。 */
internal val ChatMotionEase = DeskEase

/** 新阶段 / 新块首次入场时长（毫秒），落在 220–280ms 区间。 */
internal const val ChatEntranceMillis: Int = 260

/** 运行 → 完成等状态切换的淡入淡出时长（毫秒），落在 160–200ms 区间。 */
internal const val ChatStateFadeMillis: Int = 180

/** 折叠内容展开时长（毫秒）。 */
internal const val ChatRevealEnterMillis: Int = 240

/** 折叠内容收起 / 退出的淡出时长（毫秒），落在 160–200ms 区间。 */
internal const val ChatRevealExitMillis: Int = 180

/** 入场位移约占内容高度的比例（约 it / 5）。 */
internal const val ChatEntranceRiseFraction: Float = 0.2f

/** 单次入场位移上限：长内容块从过远处滑入会显得拖沓，封顶到 20dp。 */
internal val ChatEntranceMaxRise = 20.dp

/**
 * 计算新块入场时的纵向位移（像素）：内容高度的约 1/5，长块封顶到 [ChatEntranceMaxRise]；
 * progress 为入场进度（0 起始、1 到位），到位后位移归零。
 */
internal fun chatEntranceOffsetPx(contentHeightPx: Float, progress: Float, maxRisePx: Float): Float {
    val remaining = 1f - progress.coerceIn(0f, 1f)
    if (remaining <= 0f || contentHeightPx <= 0f) return 0f
    return minOf(contentHeightPx * ChatEntranceRiseFraction, maxRisePx.coerceAtLeast(0f)) * remaining
}

/**
 * 新阶段 / 新块首次入场的包装：淡入并自下方约 it/5 处轻移到最终位置。
 * animate 只在稳定 key 第一次出现时为 true；同一块后续的流式增量与重组复用已到位的进度，不会重播。
 * 位移与透明度都在 graphicsLayer 里读帧，不参与布局测量，不会推动列表滚动。
 */
@Composable
internal fun ChatEntrance(
    animate: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(progress) {
        if (animate && progress.value < 1f) {
            // 先按初始态完成一次测量，下一帧再起步，避免首帧直接闪出成品。
            withFrameNanos { }
            progress.animateTo(1f, tween(ChatEntranceMillis, easing = ChatMotionEase))
        }
    }
    Box(
        modifier = modifier.messageRise(progress),
    ) { content() }
}

/**
 * 按稳定单元 key 只入场一次：key 首次出现时淡入 + 轻移；之后流式增量、重组、滑出屏幕再回来都不重播。
 * 历史消息的已有 key 由列表在首次组合时登记为已见，展开旧阶段只走高度展开，不重播入场。
 */
@Composable
internal fun StageEntrance(
    threadId: String,
    messageId: String,
    unitKey: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val animate = remember(threadId, messageId, unitKey) {
        ChatAnimationMemory.claimUnit(threadId, messageId, unitKey)
    }
    ChatEntrance(animate = animate, modifier = modifier, content = content)
}

/**
 * 可中断的高度折叠：展开约 240ms，收起约 180ms 淡出并收高，使用对话统一缓动；
 * 完全收起后直接返回，不再组合、不测量内容（沿用“收起状态不渲染内容”的约定）。
 */
@Composable
internal fun ChatReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible) {
        val target = if (visible) 1f else 0f
        if (progress.value != target) {
            progress.animateTo(
                targetValue = target,
                animationSpec = tween(
                    if (visible) ChatRevealEnterMillis else ChatRevealExitMillis,
                    easing = ChatMotionEase,
                ),
            )
        }
    }
    val mounted = remember { androidx.compose.runtime.derivedStateOf { progress.value > 0f } }
    if (!visible && !mounted.value) return
    Layout(
        content = {
            Box(
                modifier = Modifier.graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = (1f - p) * size.height / 3f
                },
            ) { content() }
        },
        modifier = modifier.clipToBounds(),
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minHeight = 0))
        val height = (placeable.height * progress.value.coerceIn(0f, 1f)).roundToInt()
        layout(placeable.width, height) {
            placeable.placeRelative(0, 0)
        }
    }
}

@Composable
internal fun Modifier.messageRise(progress: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>): Modifier {
    val view = androidx.compose.ui.platform.LocalView.current
    val distance = remember(progress) { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    return onGloballyPositioned { coordinates ->
        if (distance.floatValue < 0f && progress.value < 1f) {
            distance.floatValue = (view.rootView.height - coordinates.positionInWindow().y).coerceAtLeast(0f)
        }
    }.graphicsLayer {
        val p = progress.value.coerceIn(0f, 1f)
        alpha = p
        translationY = (1f - p) * distance.floatValue.coerceAtLeast(0f)
    }
}
