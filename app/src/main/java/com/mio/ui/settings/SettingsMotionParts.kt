package com.mio.ui.settings

import com.mio.ui.components.menuTransition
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
import com.mio.motion.deskTween

/** 附属设置展开/收起：高度与透明度一起过渡，内部输入状态不重建。 */
@Composable
internal fun SettingsReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    durationMillis: Int = 240,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(deskTween(durationMillis), expandFrom = Alignment.Top) +
            slideInVertically(deskTween(320)) { -it / 8 } + fadeIn(deskTween(durationMillis)),
        exit = shrinkVertically(deskTween(durationMillis), shrinkTowards = Alignment.Top) +
            slideOutVertically(deskTween(durationMillis)) { -it / 8 } + fadeOut(deskTween(160)),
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
        transitionSpec = { menuTransition(if (targetState) 1 else -1) },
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
        transitionSpec = { menuTransition(1) },
        label = label,
    ) { value -> content(value) }
}