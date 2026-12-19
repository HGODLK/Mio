package com.deskone.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** 只切换消息层，不重复挂载旧列表，也不随流式正文更新重播。 */
@Composable
internal fun Modifier.conversationMotion(projectId: String, threadId: String, agentId: String? = null): Modifier {
    val previous = remember(projectId, threadId) { arrayOfNulls<String>(1) }
    val direction = remember(projectId, threadId, agentId) {
        when {
            agentId != null -> 1f
            previous[0] != null -> -1f
            else -> 0f
        }
    }
    val progress = remember(projectId, threadId, agentId) { Animatable(0f) }
    LaunchedEffect(progress) {
        previous[0] = agentId
        progress.animateTo(1f, deskTween(320))
    }
    return graphicsLayer {
        alpha = progress.value
        translationX = direction * minOf(size.width * 0.12f, 72.dp.toPx()) * (1f - progress.value)
        translationY = if (direction == 0f) 24.dp.toPx() * (1f - progress.value) else 0f
    }
}
