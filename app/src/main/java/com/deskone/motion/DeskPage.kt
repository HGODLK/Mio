package com.deskone.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 单页的位移 / 透明度动画状态；页面成为退出页时继续复用，保留内容组合状态。 */
@Stable
private class PageVisual<T>(val page: T) {
    val offsetDp = Animatable(Offset.Zero, Offset.VectorConverter)
    val alpha = Animatable(1f)
}

@Stable
private class PageHostState<T>(initial: T) {
    // 两层固定槽位交替使用：当前页始终在一层，退出页留在原层直到退出动画结束，
    // 这样“当前 → 退出”角色变化时页面组合状态不丢；快速连续切换时旧的退出页直接被新页替换。
    var currentLayer by mutableIntStateOf(0)
    var layer0 by mutableStateOf<PageVisual<T>?>(PageVisual(initial))
    var layer1 by mutableStateOf<PageVisual<T>?>(null)

    val current: PageVisual<T> get() = if (currentLayer == 0) layer0!! else layer1!!

    fun beginSwitch(target: T, plan: (T, T) -> PageMotionPlan?): PageMove<T>? {
        val exiting = current
        if (exiting.page == target) return null
        val motion = plan(exiting.page, target) ?: return null
        val nextLayer = 1 - currentLayer
        val returning = (if (nextLayer == 0) layer0 else layer1)?.takeIf { it.page == target }
        val entering = returning ?: PageVisual(target)
        if (nextLayer == 0) layer0 = entering else layer1 = entering
        currentLayer = nextLayer
        return PageMove(exiting = exiting, entering = entering, plan = motion, returning = returning != null)
    }

    /** 只清除刚完成退出的那一层；该层已被后续切换复用时不处理。 */
    fun finishExit(visual: PageVisual<T>) {
        if (visual === current) return
        if (layer0 === visual) layer0 = null
        if (layer1 === visual) layer1 = null
    }
}

private class PageMove<T>(val exiting: PageVisual<T>, val entering: PageVisual<T>, val plan: PageMotionPlan, val returning: Boolean)

/**
 * 可打断的页面切换宿主：最多只保留当前页（唯一可交互）和一个退出页（禁用指针与无障碍语义）。
 * 新切换立即丢弃尚未退完的旧退出页，不会堆积多个仍可交互的设置页面。
 * 进入页从 [plan] 的起点动画到 0dp / 1f；退出页从当前值继续动画到目标值，因此中途切换也能接着动。
 */
@Composable
internal fun <T> DeskPageHost(
    target: T,
    modifier: Modifier = Modifier,
    plan: (initial: T, target: T) -> PageMotionPlan?,
    content: @Composable (T) -> Unit,
) {
    val state = remember { PageHostState(target) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(target) {
        val move = state.beginSwitch(target, plan) ?: return@LaunchedEffect
        focusManager.clearFocus(force = true)
        fun offset(value: Float) = if (move.plan.horizontal) Offset(value, 0f) else Offset(0f, value)
        if (!move.returning) {
            move.entering.offsetDp.snapTo(offset(move.plan.enteringOffsetDp))
            move.entering.alpha.snapTo(move.plan.enteringAlpha)
        }
        val delay = if (move.returning) 0 else move.plan.enteringDelayMillis
        val enterSpec = tween<Float>(move.plan.enteringDurationMillis, delay, DeskEase)
        val exitSpec = tween<Float>(move.plan.exitingDurationMillis, move.plan.exitingDelayMillis, DeskEase)
        coroutineScope {
            launch {
                coroutineScope {
                    launch { move.exiting.offsetDp.animateTo(offset(move.plan.exitingOffsetDp), deskTween(move.plan.exitingDurationMillis, move.plan.exitingDelayMillis)) }
                    launch { move.exiting.alpha.animateTo(move.plan.exitingAlpha, exitSpec) }
                }
                state.finishExit(move.exiting)
            }
            launch {
                coroutineScope {
                    launch { move.entering.offsetDp.animateTo(Offset.Zero, deskTween(move.plan.enteringDurationMillis, delay)) }
                    launch { move.entering.alpha.animateTo(1f, enterSpec) }
                }
            }
        }
    }
    Box(modifier.clipToBounds()) {
        PageLayer(state.layer0, state.currentLayer == 0, content)
        PageLayer(state.layer1, state.currentLayer == 1, content)
    }
}

@Composable
private fun <T> PageLayer(
    visual: PageVisual<T>?,
    current: Boolean,
    content: @Composable (T) -> Unit,
) {
    if (visual == null) return
    key(visual.page) {
        val base = Modifier
            .fillMaxSize()
            .zIndex(if (current) 1f else 0f)
            .graphicsLayer {
                val distance = (size.width / 480.dp.toPx()).coerceIn(0.7f, 1.25f)
                translationX = visual.offsetDp.value.x.dp.toPx() * distance
                translationY = visual.offsetDp.value.y.dp.toPx() * distance
                alpha = visual.alpha.value
            }
        val layerModifier = if (current) {
            base
        } else {
            base
                .pointerInput(Unit) {
                    // 退出页只负责动画展示：在 Initial 阶段吞掉指针事件，内部控件不再响应点击与悬停。
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    }
                }
                .clearAndSetSemantics { }
        }
        Box(layerModifier) { content(visual.page) }
    }
}

/** 二级页左右切换：进入子页面右向左，返回父页面左向右，位移 28dp、时长 240ms。 */
@Composable
internal fun <T> DeskPage(page: T, order: (T) -> Int, content: @Composable (T) -> Unit) {
    DeskPageHost(
        target = page,
        plan = { initial, target ->
            if (initial == target) null else SettingsTransitions.horizontal(forward = order(target) >= order(initial))
        },
        content = content,
    )
}
