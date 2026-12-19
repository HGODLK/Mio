package com.deskone.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import com.deskone.ui.components.DeskIconButton
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.ui.unit.dp
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.delay

/** 消息与回复下方的轻量图标操作槽位。 */
@Composable
internal fun MessageActionIconBar(
    copyText: String,
    copyDescription: String,
    onBranch: () -> Unit,
    onEdit: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (copyText.isBlank()) return
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    var copied by remember(copyText) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    copyToClipboard(context, copyText)
                    copied = true
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = if (copied) "已复制" else copyDescription,
                tint = if (copied) palette.cdp else palette.textMuted,
                modifier = Modifier.size(15.dp),
            )
        }
        if (onEdit != null) DeskIconButton(Icons.Rounded.Edit, "原地编辑并重新生成", onEdit, size = 28.dp, iconSize = 16.dp)
        DeskIconButton(Icons.AutoMirrored.Rounded.CallSplit, "从此消息原生分叉", onBranch, size = 28.dp, iconSize = 16.dp)
    }
}

/**
 * 助手回复尾栏的轻量操作栏：复制与分叉两个图标从尾栏出现起始终占位显示，不因正文为空或本轮运行中而消失或抖动。
 * - 复制：正文为空时置灰不可点；有正文后可复制当前快照，成功后显示约 1.4 秒 Check。
 *   “已复制”状态按 messageId 记忆，不随流式正文增长逐 token 重置。
 * - 分叉：本轮运行中置灰不可点，并明确提示“本轮结束后可从此消息分叉”；缺少锚点的历史回复同样置灰并说明原因。
 */
@Composable
internal fun AssistantReplyActionBar(
    threadId: String,
    messageId: String,
    copyText: String,
    branchState: ReplyBranchState,
    onBranch: () -> Unit,
    modifier: Modifier = Modifier,
    copyDescription: String = "复制回复",
) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val canCopy = copyText.isNotBlank()
    // 按会话 + 消息 id 记忆，正文流式追加不会重置提示，切到同样使用 turn-N 的另一会话也不会串“已复制”。
    var copied by remember(threadId, messageId) { mutableStateOf(false) }
    // 连续点击复制时自增计数重启提示计时，每次都完整显示约 1.4 秒 Check。
    var copyTick by remember(threadId, messageId) { mutableIntStateOf(0) }
    LaunchedEffect(copyTick) {
        if (copyTick > 0) {
            delay(1400)
            copied = false
        }
    }
    // 点击时始终复制当前最新快照，避免持有旧的正文 lambda。
    val latestCopyText by rememberUpdatedState(copyText)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val copyLabel = when {
            !canCopy -> "暂无可复制的正文"
            copied -> "已复制"
            else -> copyDescription
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = canCopy) {
                    copyToClipboard(context, latestCopyText)
                    copied = true
                    copyTick++
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (copied && canCopy) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = copyLabel,
                tint = when {
                    !canCopy -> palette.textMuted.copy(alpha = 0.45f)
                    copied -> palette.cdp
                    else -> palette.textMuted
                },
                modifier = Modifier.size(15.dp),
            )
        }
        val branchEnabled = branchState == ReplyBranchState.READY
        val branchLabel = when (branchState) {
            ReplyBranchState.READY -> "从此消息原生分叉"
            ReplyBranchState.WAITING_FOR_TURN_END -> "本轮结束后可从此消息分叉"
            ReplyBranchState.UNAVAILABLE -> "此消息缺少分叉定位信息"
        }
        DeskIconButton(
            icon = Icons.AutoMirrored.Rounded.CallSplit,
            contentDescription = branchLabel,
            onClick = onBranch,
            enabled = branchEnabled,
            size = 28.dp,
            iconSize = 16.dp,
        )
    }
}
