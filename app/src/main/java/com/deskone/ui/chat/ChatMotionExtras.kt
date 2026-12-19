package com.deskone.ui.chat

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.delay

/*
 * 对话消息展示的补充动效：
 * 1. 审批 / 提问卡从“等待处理”收起到“已处理结果行”的可中断交叉淡换并收回高度；
 * 2. 目录 / 搜索跳转定位后的目标消息短暂高亮，只画背景、不改布局。
 */

/**
 * 同一位置两种状态的可中断切换：淡入淡出并在 [SizeTransform] 里用统一缓动收放高度，
 * 用于授权请求从等待卡片收起为一行结果，避免高度硬切顶动列表。
 */
@Composable
internal fun ChatStateSwap(
    showPrimary: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (Boolean) -> Unit,
) {
    AnimatedContent(
        targetState = showPrimary,
        transitionSpec = {
            (fadeIn(deskTween(ChatEntranceMillis)) togetherWith fadeOut(deskTween(ChatRevealExitMillis)))
                .using(SizeTransform(clip = true) { _, _ -> deskTween(ChatRevealEnterMillis) })
        },
        modifier = modifier.fillMaxWidth(),
        label = label,
    ) { primary -> content(primary) }
}

/** 定位高亮的当前目标：消息 id 与触发计数（连续跳转同一消息也能重新高亮）。 */
internal data class ChatItemHighlight(val messageId: String?, val tick: Int)

/**
 * 定位高亮：只有目标条目播放，淡入约 260ms，停留约 0.9 秒后淡出 180ms；
 * 只在 drawBehind 里画圆角浅底，不参与布局测量，也不会推动列表滚动。
 */
@Composable
internal fun ChatLocateHighlight(
    active: Boolean,
    tick: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(active, tick) {
        if (!active || tick <= 0) {
            if (progress.value > 0f) progress.animateTo(0f, deskTween(ChatRevealExitMillis))
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        progress.animateTo(1f, deskTween(ChatEntranceMillis))
        delay(ChatLocateHighlightHoldMillis)
        progress.animateTo(0f, deskTween(ChatRevealExitMillis))
    }
    Box(
        modifier = modifier.drawBehind {
            val p = progress.value.coerceIn(0f, 1f)
            if (p <= 0f) return@drawBehind
            drawRoundRect(
                color = palette.accent.copy(alpha = ChatLocateHighlightAlpha * p),
                cornerRadius = CornerRadius(14.dp.toPx()),
            )
        },
    ) { content() }
}

/** 定位高亮停留时长（毫秒）：足够看清目标，又不长期占用浅底。 */
internal const val ChatLocateHighlightHoldMillis: Long = 900L

/** 定位高亮最大底色透明度。 */
internal const val ChatLocateHighlightAlpha: Float = 0.14f