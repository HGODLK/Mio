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
internal fun Modifier.conversationMotion(projectId: String, threadId: String): Modifier {
    val progress = remember(projectId, threadId) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, deskTween(205)) }
    return graphicsLayer {
        alpha = 0.35f + 0.65f * progress.value
        translationY = 8.dp.toPx() * (1f - progress.value)
    }
}
