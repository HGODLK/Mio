package com.mio.ui.components

import androidx.compose.animation.*
import com.mio.motion.deskTween

// 与播放页的多歌手菜单一致，尺寸由切页动画独占，避免外层再追一次高度。
internal fun <T> AnimatedContentTransitionScope<T>.menuTransition(direction: Int): ContentTransform =
    ((fadeIn(deskTween(240)) + slideInVertically(deskTween(320)) { direction * it / 8 })
        togetherWith (fadeOut(deskTween(160)) + slideOutVertically(deskTween(240)) { -direction * it / 8 }))
        .using(SizeTransform(clip = true) { _, _ -> deskTween(240) })
