package com.deskone.ui.terminal

import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.termux.view.TerminalView
import kotlin.math.roundToInt

/**
 * 终端轻量动效件：按钮按压反馈、状态位切换淡入、可中断折叠条与键盘焦点联动。
 * 只动轻量覆盖层与 graphicsLayer，不重建、不重复挂载 TerminalView。
 */

/** 终端状态按钮（重试启动 / 重新启动）的按压缩放反馈。 */
@Composable
internal fun TerminalPressBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pressedScale: Float = 0.94f,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = deskTween(if (pressed) 70 else 150),
        label = "终端按钮按压",
    )
    Box(
        modifier = modifier
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        content = content,
    )
}

/** 状态内容切换时淡入并轻微上移；同一状态内的进度/输出更新不重播。 */
@Composable
internal fun TerminalStatusTransition(
    stateKey: Any,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(stateKey) {
        progress.snapTo(0f)
        // 先按初始态完成一帧布局再起步，避免首帧闪出成品。
        withFrameNanos { }
        progress.animateTo(1f, deskTween(220))
    }
    Box(
        modifier.graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            alpha = p
            translationY = (1f - p) * 8.dp.toPx()
        },
    ) { content() }
}

/** 可中断高度折叠条：用于终端状态提示与失败/结束操作条，收起后不占空间、不再测量内容。 */
@Composable
internal fun TerminalFadeCollapse(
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
                    translationY = (1f - p) * 8.dp.toPx()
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
 * 终端画面与软键盘的联动：只持有当前挂载的 TerminalView 引用，
 * 由标题栏按钮/菜单关闭/输入法状态变化触发聚焦或收键盘，不改变 TerminalView 本身行为。
 */
internal class TerminalKeyboardLink {
    var view: TerminalView? = null

    /** 聚焦终端并唤起输入法；视图已分离时忽略。 */
    fun show() {
        val target = view ?: return
        if (!target.isAttachedToWindow) return
        target.requestFocus()
        target.post {
            if (!target.isAttachedToWindow) return@post
            target.requestFocus()
            target.context.getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(target, 0)
        }
    }

    /** 收起输入法但不放弃终端焦点，下一次点击终端可立即恢复输入。 */
    fun hide() {
        val target = view ?: return
        if (!target.isAttachedToWindow) return
        target.context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(target.windowToken, 0)
    }
}