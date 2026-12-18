package com.deskone.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds

@Composable
internal fun <T> DeskPage(page: T, order: (T) -> Int, content: @Composable (T) -> Unit) {
    AnimatedContent(page, modifier = Modifier.clipToBounds(), transitionSpec = {
        val direction = if (order(targetState) >= order(initialState)) 1 else -1
        val duration = if (direction > 0) 360 else 300
        val enter = slideInHorizontally(deskTween(duration)) { direction * it / 12 } + fadeIn(deskTween(240, 40))
        val exit = slideOutHorizontally(deskTween(230)) { -direction * it / 20 } + fadeOut(deskTween(140))
        (enter togetherWith exit).using(null)
    }, label = "页面切换") { content(it) }
}
