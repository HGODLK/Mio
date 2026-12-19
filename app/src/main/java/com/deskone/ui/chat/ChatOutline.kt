package com.deskone.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Toc
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.UiScalePolicy
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.LocalUiScalePercent
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskGlassDefaults
import com.deskone.ui.components.WindowGlass

/*
 * 长对话目录：按用户提问生成可跳转条目，入口放在消息列表浮层内（不占顶栏和输入框）。
 * 跳转复用现有 messageTarget 定位链路，条目在当前渲染窗口之外时会先逐页加载更早历史再定位。
 */

/** 目录入口门槛：至少两个提问才显示（单轮问答没有跳转意义）。 */
internal const val ChatOutlineMinQuestions: Int = 2

/** 目录条目摘要最多保留的字符数，超出截断并补省略号。 */
internal const val ChatOutlineLabelMaxChars: Int = 42

private const val ChatOutlinePopupMaxWidthDp = 360
private const val ChatOutlinePopupMinWidthDp = 180
private const val ChatOutlinePopupHorizontalMarginDp = 24

private val ChatOutlineWhitespace = Regex("\\s+")

/** 一条用户提问的目录项：保留消息 id 供定位，编号按对话顺序从 1 开始。 */
internal data class ChatOutlineEntry(
    val messageId: String,
    val number: Int,
    val label: String,
)

/** 从消息列表提取目录：只收录用户提问并按原始顺序编号，空白且无图的消息不生成条目（纯函数）。 */
internal fun buildChatOutline(messages: List<ChatMessage>): List<ChatOutlineEntry> {
    val entries = ArrayList<ChatOutlineEntry>()
    messages.forEach { message ->
        if (message.role != MessageRole.USER) return@forEach
        val label = chatOutlineLabel(message)
        if (label.isNotEmpty()) {
            entries += ChatOutlineEntry(messageId = message.id, number = entries.size + 1, label = label)
        }
    }
    return entries
}

/** 单条提问摘要：折叠换行与多余空白；纯图片消息显示“图片消息”；超长按字符上限截断。 */
internal fun chatOutlineLabel(message: ChatMessage, maxChars: Int = ChatOutlineLabelMaxChars): String {
    val normalized = message.content
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .replace(ChatOutlineWhitespace, " ")
        .trim()
    if (normalized.isEmpty()) return if (message.imageIds.isNotEmpty()) "图片消息" else ""
    if (maxChars <= 0) return ""
    if (normalized.length <= maxChars) return normalized
    return normalized.take(maxChars).trimEnd() + "…"
}

/** 目录入口是否显示：按实际条目数判断，与 UI 使用同一规则。 */
internal fun chatOutlineAvailable(entries: List<ChatOutlineEntry>): Boolean =
    entries.size >= ChatOutlineMinQuestions

/** 弹层宽度（按当前界面缩放折算后的 dp）：平板封顶 360dp，手机自动留出左右边距。 */
internal fun chatOutlinePopupWidthDp(screenWidthDp: Int, uiScalePercent: Int): Int {
    val scale = UiScalePolicy.scale(uiScalePercent).coerceAtLeast(0.1f)
    val available = screenWidthDp / scale - ChatOutlinePopupHorizontalMarginDp
    return available.coerceAtMost(ChatOutlinePopupMaxWidthDp.toFloat())
        .coerceAtLeast(ChatOutlinePopupMinWidthDp.toFloat())
        .toInt()
}

/** 弹层内目录列表最大高度：按缩放后的屏幕高度留出标题和上下空间，横竖屏都不盖满屏幕。 */
internal fun chatOutlineListHeightDp(screenHeightDp: Int, uiScalePercent: Int): Int {
    val scale = UiScalePolicy.scale(uiScalePercent).coerceAtLeast(0.1f)
    val scaled = screenHeightDp / scale
    return (scaled * 0.45f).coerceIn(150f, 360f).toInt()
}

/**
 * 对话目录入口与弹层：入口悬浮在消息列表底部右侧，点击打开按提问排序的目录；
 * 目录项点击回调 [onJump]，弹层尺寸按屏幕与整体界面缩放自适应，兼顾平板横竖屏和手机。
 */
@Composable
internal fun ChatOutlineControl(
    threadId: String,
    entries: List<ChatOutlineEntry>,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val available = chatOutlineAvailable(entries)
    // 弹层展开状态按会话隔离：切换对话不把上一会话的目录留在屏幕上。
    var expanded by remember(threadId) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(available) { if (!available) expanded = false }
    val configuration = LocalConfiguration.current
    val scalePercent = LocalUiScalePercent.current
    val popupWidth = remember(configuration.screenWidthDp, scalePercent) {
        chatOutlinePopupWidthDp(configuration.screenWidthDp, scalePercent).dp
    }
    val listHeight = remember(configuration.screenHeightDp, scalePercent) {
        chatOutlineListHeightDp(configuration.screenHeightDp, scalePercent).dp
    }

    Box(modifier) {
        AnimatedVisibility(
            visible = available,
            enter = fadeIn(deskTween(180)) + slideInVertically(deskTween(180)) { it / 3 },
            exit = fadeOut(deskTween(140)) + slideOutVertically(deskTween(140)) { it / 3 },
        ) {
            Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
                WindowGlass(
                    shape = RoundedCornerShape(99.dp),
                    modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable { expanded = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Toc,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text("目录", color = palette.textSecondary, fontSize = DeskType.detail)
                    }
                }
            }
        }
    }
    AnchoredPopup(
        expanded = expanded && available,
        onDismiss = { expanded = false },
        anchorBounds = anchor,
        modifier = Modifier.width(popupWidth),
    ) {
        WindowGlass(
            modifier = Modifier.fillMaxWidth().padding(2.dp),
            shape = RoundedCornerShape(DeskGlassDefaults.MenuCornerRadius),
        ) {
            ChatOutlinePopupContent(
                entries = entries,
                maxListHeight = listHeight,
                onJump = { messageId ->
                    expanded = false
                    onJump(messageId)
                },
            )
        }
    }
}

@Composable
private fun ChatOutlinePopupContent(
    entries: List<ChatOutlineEntry>,
    maxListHeight: Dp,
    onJump: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp)) {
            Text("对话目录", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
            Text("共 ${entries.size} 个提问 · 点击跳转", color = palette.textMuted, fontSize = DeskType.caption)
        }
        DeskDivider(color = palette.subtle.copy(alpha = 0.6f))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(entries, key = { it.messageId }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onJump(entry.messageId) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = entry.number.toString(),
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        modifier = Modifier.width(22.dp).padding(top = 2.dp),
                    )
                    Text(
                        text = entry.label,
                        color = palette.textSecondary,
                        fontSize = DeskType.detail,
                        lineHeight = 19.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}