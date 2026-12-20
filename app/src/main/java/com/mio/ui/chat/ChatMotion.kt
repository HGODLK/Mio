package com.mio.ui.chat

import androidx.compose.animation.core.Animatable
import com.mio.motion.DeskEase
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/*
 * 对话阶段与块级动效：参考 MusicOne 的节奏（CubicBezierEasing(.2f, 0f, 0f, 1f)），
 * 新阶段 / 新块首次入场淡入 + 位移，同一块流式增量不重播；折叠收起约 180ms 淡出并收高。
 */

/** 对话入场与状态过渡统一使用的缓动：起步快、落位稳，不回弹。 */
internal typealias FoldProgress = Animatable<Float, androidx.compose.animation.core.AnimationVector1D>

internal val ChatMotionEase = DeskEase

/** 新阶段 / 新块首次入场时长（毫秒），落在 220–280ms 区间。 */
internal const val ChatEntranceMillis: Int = 240

/** 运行 → 完成等状态切换的淡入淡出时长（毫秒），落在 160–200ms 区间。 */
internal const val ChatStateFadeMillis: Int = 180

/** 折叠内容展开时长（毫秒）。 */
internal const val ChatRevealEnterMillis: Int = 240

/** 折叠内容收起 / 退出的淡出时长（毫秒），落在 160–200ms 区间。 */
internal const val ChatRevealExitMillis: Int = 180

internal fun chatEntranceOffsetPx(distance: Float, progress: Float): Float =
    distance * (1f - progress.coerceIn(0f, 1f))

/**
 * 按稳定单元 key 只入场一次：key 首次出现时从下方短距离淡入；之后流式增量、重组、滑出屏幕再回来都不重播。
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
    val progress = remember(threadId, messageId, unitKey) {
        Animatable(if (animate && !com.mio.motion.DeskMotionDurationScale.reduceMotion) 0f else 1f)
    }
    LaunchedEffect(progress) {
        if (progress.value < 1f) {
            withFrameNanos { }
            progress.animateTo(1f, com.mio.motion.deskTween(ChatEntranceMillis))
        }
    }
    Box(modifier.messageRise(progress), propagateMinConstraints = true) { content() }
}

/**
 * 可中断的高度折叠：展开约 240ms，收起约 180ms 淡出并收高，使用对话统一缓动；
 * 完全收起后直接返回，不再组合、不测量内容（沿用“收起状态不渲染内容”的约定）。
 */
@Composable
internal fun ChatReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    animateInitially: Boolean = false,
    shared: FoldProgress? = null,
    content: @Composable () -> Unit,
) {
    val local = remember(shared == null) { Animatable(if (visible && (!animateInitially || shared != null)) 1f else 0f) }
    val progress = shared ?: local
    if (shared == null) LaunchedEffect(visible) {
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
    val mounted = remember(progress) { androidx.compose.runtime.derivedStateOf { progress.value > 0f } }
    if (!visible && !mounted.value) return
    Layout(
        content = {
            Box(
                modifier = Modifier.graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = -(1f - p) * 12.dp.toPx()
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
    if (com.mio.motion.DeskMotionDurationScale.reduceMotion) return this
    return graphicsLayer {
        val p = progress.value.coerceIn(0f, 1f)
        alpha = p
        translationY = chatEntranceOffsetPx(12.dp.toPx(), p)
    }
}

@Composable
internal fun ToolEntrance(added: Boolean, content: @Composable () -> Unit) {
    val progress = remember { Animatable(if (added && !com.mio.motion.DeskMotionDurationScale.reduceMotion) 0f else 1f) }
    LaunchedEffect(progress) {
        if (progress.value < 1f) progress.animateTo(1f, com.mio.motion.deskTween(ChatEntranceMillis))
    }
    Box(Modifier.messageRise(progress), propagateMinConstraints = true) { content() }
}

/** 手动折叠时保留同一列表项直到退场结束，流式追加仍走原有入场。 */
@Composable
internal fun FoldedUnit(item: ChatItem, modifier: Modifier, content: @Composable () -> Unit) {
    if (item is ChatStageReasoningItem || item is ChatStageToolGroupItem) {
        ChatReveal(item.foldMotion != false, modifier, animateInitially = item.foldMotion == true, shared = item.foldProgress) {
            Box(Modifier.padding(top = item.topGap)) { content() }
        }
    } else Box(modifier) { content() }
}

// 过程行消失后，正文、卡片或尾栏会直接接在阶段头后。把这段间距也纳入同一条动画。
internal fun List<ChatItem>.collapsedTopGap(index: Int): androidx.compose.ui.unit.Dp {
    val item = this[index]
    val previous = getOrNull(index - 1) ?: return item.topGap
    if (previous.foldMotion == null || previous.messageId != item.messageId ||
        item is ChatStageHeaderItem || item is ChatStageReasoningItem || item is ChatStageToolGroupItem
    ) return item.topGap
    var before = index - 1
    while (before >= 0 && this[before].foldMotion != null) before--
    val after = if (getOrNull(before) is ChatStageHeaderItem) ChatItemSpacing.AfterStageHeaderCollapsed else 0.dp
    val removed = if (previous is ChatStageReasoningItem) ChatItemSpacing.AfterReasoning else 0.dp
    return item.topGap - removed + after
}

internal fun Modifier.chatItemGap(items: List<ChatItem>, index: Int, first: Boolean = false): Modifier {
    val item = items[index]
    if (first || item is ChatStageReasoningItem || item is ChatStageToolGroupItem) return this
    val progress = items.getOrNull(index - 1)?.foldProgress ?: return padding(top = item.topGap)
    val collapsed = items.collapsedTopGap(index)
    val expanded = item.topGap
    return layout { measurable, constraints ->
        val gap = androidx.compose.ui.unit.lerp(collapsed, expanded, progress.value.coerceIn(0f, 1f)).roundToPx()
        val child = measurable.measure(constraints)
        layout(child.width, child.height + gap) { child.placeRelative(0, gap) }
    }
}
