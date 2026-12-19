package com.deskone.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.deskone.motion.deskTween

/** 附属设置展开/收起：高度与透明度一起过渡，内部输入状态不重建。 */
@Composable
internal fun SettingsReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    durationMillis: Int = 220,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(deskTween(durationMillis), expandFrom = Alignment.Top) +
            fadeIn(deskTween((durationMillis - 40).coerceAtLeast(80))),
        exit = shrinkVertically(deskTween((durationMillis - 50).coerceAtLeast(80)), shrinkTowards = Alignment.Top) +
            fadeOut(deskTween(130)),
    ) {
        content()
    }
}

/** 搜索结果与分类列表切换：按方向轻微位移并淡入淡出，不打断已有滚动位置。 */
@Composable
internal fun SettingsSearchSwitch(
    searching: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (Boolean) -> Unit,
) {
    AnimatedContent(
        targetState = searching,
        modifier = modifier,
        transitionSpec = {
            val direction = if (targetState) 1f else -1f
            (
                fadeIn(deskTween(200)) +
                    slideInVertically(deskTween(240)) { height -> (height / 18f * direction).toInt() }
                ) togetherWith (
                fadeOut(deskTween(140)) +
                    slideOutVertically(deskTween(160)) { height -> (-height / 24f * direction).toInt() }
                )
        },
        label = "搜索与分类切换",
    ) { value -> content(value) }
}

/** 随状态变化的附属内容切换：只对状态键变化做一次轻量淡入和位移，不重播外层页面动画。 */
@Composable
internal fun SettingsStateSwitch(
    target: Any?,
    modifier: Modifier = Modifier,
    label: String = "设置状态内容",
    content: @Composable (Any?) -> Unit,
) {
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = {
            (
                fadeIn(deskTween(190)) +
                    slideInVertically(deskTween(220)) { height -> height / 22 }
                ) togetherWith (
                fadeOut(deskTween(120)) +
                    slideOutVertically(deskTween(140)) { height -> -height / 26 }
                )
        },
        label = label,
    ) { value -> content(value) }
}