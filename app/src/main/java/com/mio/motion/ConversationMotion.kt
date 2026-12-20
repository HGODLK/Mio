package com.mio.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import com.mio.theme.LocalDeskPalette
import kotlinx.coroutines.withTimeoutOrNull

private data class ConversationKey(val project: String, val thread: String, val child: String?, val revision: Long)

@Composable
internal fun Modifier.conversationMotion(
    projectId: String, threadId: String, agentId: String?, ready: Boolean, revision: Long,
): Modifier {
    val target = ConversationKey(projectId, threadId, agentId, revision)
    val previous = remember { mutableStateOf(target) }
    val direction = remember(target) {
        val old = previous.value
        when {
            old.project != projectId -> 2
            old.thread != threadId -> 0
            old.child == null && agentId != null -> 1
            old.child != null && agentId == null -> -1
            else -> 0
        }
    }
    SideEffect { previous.value = target }
    return retainedSwitch(target, ready, direction)
}

private class RetainedFrame {
    var recorded = false
    var current = 0
    var retained = false
}

/**
 * 只保留上一帧绘制指令，旧页面不参与输入和布局。新内容始终在底层完整绘制，
 * 上层旧画面逐渐透出新内容，避免两个半透明页面同时露出底色。
 */
@Composable
internal fun Modifier.retainedSwitch(target: Any?, ready: Boolean = true, direction: Int = 0, opaque: Boolean = true, waitMillis: Long = 360L): Modifier {
    val base = LocalDeskPalette.current.base
    val first = rememberGraphicsLayer()
    val second = rememberGraphicsLayer()
    val frame = remember { RetainedFrame() }
    val slot = remember(target) { if (frame.recorded) 1 - frame.current else 0 }
    val progress = remember(target) { Animatable(if (frame.recorded) 0f else 1f) }
    val latestReady by rememberUpdatedState(ready)
    LaunchedEffect(progress) {
        if (progress.value == 1f) return@LaunchedEffect
        if (DeskMotionDurationScale.reduceMotion) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        // 加载慢时交给新页自身的进度或重试界面，避免陈旧画面长期遮住操作。
        withTimeoutOrNull(waitMillis) {
            while (!latestReady) withFrameNanos { }
        }
        withFrameNanos { }
        progress.animateTo(1f, deskTween(260))
    }
    return clipToBounds().drawWithContent {
        val current = if (slot == 0) first else second
        val old = if (slot == 0) second else first
        current.alpha = 1f
        current.record {
            if (opaque) drawRect(base)
            this@drawWithContent.drawContent()
        }
        frame.current = slot
        frame.recorded = true
        val p = progress.value
        if (!opaque) current.alpha = p
        val rise = when (direction) { 2 -> 12.dp.toPx(); -2 -> -12.dp.toPx(); else -> 0f }
        val travel = (if (direction == 2 || direction == -2) 0 else direction.coerceIn(-1, 1)) * minOf(22.dp.toPx(), size.width * 0.06f)
        translate(left = travel * (1f - p), top = rise * (1f - p)) { drawLayer(current) }
        if (p == 1f && frame.retained) {
            old.record { }
            frame.retained = false
        }
        if (p < 1f) {
            frame.retained = true
            old.alpha = 1f - p
            translate(left = -travel * p, top = -rise * p) { drawLayer(old) }
        }
    }
}
