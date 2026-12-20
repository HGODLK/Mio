package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.deskone.core.model.ChatTurn
import com.deskone.core.model.TurnStatsSummary
import com.deskone.theme.LocalDeskPalette
import com.deskone.motion.deskTween
import kotlin.math.roundToInt
import kotlin.math.sqrt
import com.deskone.theme.DeskType
import com.deskone.ui.ProvideUiScaleDensity

private val RailWidth = 22.dp

/** 悬停目标：第几轮 + 该刻度的窗口坐标，用于把预览卡贴到标尺右侧。 */
private data class TurnHover(val turnIndex: Int, val anchor: Rect)

/**
 * 悬浮半透明的对话轮次标尺：每条刻度是一轮，长短反映该轮回答体量，不占对话列表布局。
 * 滚轮或拖动上下滑动；悬停刻度预览该轮提问与回答摘要；点击刻度跳到该轮开头。
 */
@Composable
fun TurnStatsRail(
    summary: TurnStatsSummary,
    activeTurnIndex: Int,
    onSelectTurn: (ChatTurn) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val listState = rememberLazyListState()
    var hover by remember { mutableStateOf<TurnHover?>(null) }

    LaunchedEffect(summary.turnCount) {
        if (summary.turnCount > 0) listState.animateScrollToItem(summary.turnCount - 1)
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .width(RailWidth)
            .heightIn(max = 520.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.composer.copy(alpha = 0.42f))
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(summary.turns, key = { it.index }) { turn ->
            TurnTick(
                turn = turn,
                maxChars = summary.maxAnswerChars,
                active = turn.index == activeTurnIndex,
                onClick = { onSelectTurn(turn) },
                onHoverChange = { index, anchor, enter ->
                    val current = hover
                    if (enter) hover = TurnHover(index, anchor) else if (current?.turnIndex == index) hover = null
                },
            )
        }
    }

    var retained by remember { mutableStateOf<TurnHover?>(null) }
    val pending = hover
    androidx.compose.runtime.SideEffect { if (pending != null) retained = pending }
    val opacity = androidx.compose.animation.core.animateFloatAsState(
        if (pending == null) 0f else 1f, com.deskone.motion.deskTween(160), label = "轮次预览")
    val current = pending ?: retained
    if (current != null && (pending != null || opacity.value > 0f)) {
        val turn = summary.turns.firstOrNull { it.index == current.turnIndex }
        if (turn != null) {
            TurnPeekPopup(anchor = current.anchor, opacity = { opacity.value }) { TurnPeek(turn) }
        }
    }
}

@Composable
private fun TurnTick(
    turn: ChatTurn,
    maxChars: Int,
    active: Boolean,
    onClick: () -> Unit,
    onHoverChange: (Int, Rect, Boolean) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val interaction = remember(turn.index) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var bounds by remember(turn.index) { mutableStateOf(Rect.Zero) }
    LaunchedEffect(hovered) { onHoverChange(turn.index, bounds, hovered) }

    val ratio = if (maxChars <= 0) 0f else sqrt(turn.answerChars.toFloat() / maxChars).coerceIn(0f, 1f)
    val barWidth = (8f + 10f * ratio).dp
    val barColor = when {
        hovered -> palette.accent
        active -> palette.textPrimary
        else -> palette.strong
    }
    val animatedColor by animateColorAsState(barColor, deskTween(180), label = "轮次高亮颜色")
    val animatedWidth by animateDpAsState(barWidth, deskTween(180), label = "轮次高亮宽度")
    val animatedHeight by animateDpAsState(if (active || hovered) 2.5.dp else 2.dp, deskTween(140), label = "轮次高亮高度")
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(14.dp)
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(animatedWidth)
                .height(animatedHeight)
                .clip(RoundedCornerShape(1.5.dp))
                .background(animatedColor),
        )
    }
}

private class TurnTipPositionProvider(private val anchor: Rect, private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - 8).coerceAtLeast(8)
        val x = (anchor.right.roundToInt() + gapPx).coerceIn(8, maxX)
        val centered = anchor.top.roundToInt() + anchor.height.roundToInt() / 2 - popupContentSize.height / 2
        val maxY = (windowSize.height - popupContentSize.height - 8).coerceAtLeast(8)
        return IntOffset(x, centered.coerceIn(8, maxY))
    }
}

@Composable
private fun TurnPeekPopup(anchor: Rect, opacity: () -> Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val gapPx = with(density) { 10.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(anchor, gapPx) { TurnTipPositionProvider(anchor, gapPx) },
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        // Popup 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        ProvideUiScaleDensity {
            com.deskone.ui.components.WindowGlass(modifier = Modifier.graphicsLayer { alpha = opacity(); translationY = (1f - alpha) * 5.dp.toPx() }, shape = RoundedCornerShape(14.dp)) { content() }
        }
    }
}

/** 悬停预览：该轮提问（一行）+ 回答摘要（数行）。 */
@Composable
private fun TurnPeek(turn: ChatTurn) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = Modifier
            .width(320.dp)
            .clip(RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = questionPreview(turn),
            color = palette.textPrimary,
            fontSize = DeskType.detail,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = answerPreview(turn),
            color = palette.textSecondary,
            fontSize = DeskType.detail,
            lineHeight = 20.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun questionPreview(turn: ChatTurn): String {
    val text = turn.question.replace(Regex("\\s+"), " ").trim()
    return text.ifBlank { "（无提问文本）" }
}

private fun answerPreview(turn: ChatTurn): String {
    val lines = turn.answer.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(4).toList()
    if (lines.isEmpty()) {
        return when {
            turn.streaming -> "正在生成回复…"
            turn.failed -> turn.assistant?.error ?: "请求失败"
            else -> "（无回复正文）"
        }
    }
    val joined = lines.joinToString(" ")
    return if (joined.length > 140) joined.take(140) + "…" else joined
}
