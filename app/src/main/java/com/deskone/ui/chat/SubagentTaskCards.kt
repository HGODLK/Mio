package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.state.SubagentItem
import com.deskone.state.ThreadSubagentState
import com.deskone.state.orderSubagentsForTasks
import com.deskone.state.subagentStatusLabel
import com.deskone.state.subagentTone
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/**
 * 子代理任务卡片区（挂在聊天顶栏下方）：横向滚动的任务卡片 + 一键停止全部 + 待授权卡片。
 * 待授权子代理（审批/提问）排在最前并直接给出可操作卡片（授权优先）；子代理自己的对话只在独立视图里展示。
 */
@Composable
internal fun SubagentTaskSection(
    graph: AppGraph,
    threadId: String,
    state: ThreadSubagentState,
    stopSupported: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val ordered = remember(state.items) { orderSubagentsForTasks(state.items) }
    val running = state.items.count { it.running }
    val pending = state.pendingAuthorizationCount
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("子代理任务", color = palette.textSecondary, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
            val summary = buildString {
                append("${state.items.size} 个")
                if (running > 0) append(" · $running 运行中")
                if (pending > 0) append(" · $pending 待授权")
            }
            Text(
                summary, color = palette.textMuted, fontSize = DeskType.caption,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (running > 0 && stopSupported) {
                Text(
                    text = "停止全部",
                    color = palette.danger,
                    fontSize = DeskType.caption,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { graph.agent.stopAllSubagents(threadId) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        state.notice?.let { notice ->
            Text(
                text = notice,
                color = palette.approval,
                fontSize = DeskType.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { graph.agent.dismissSubagentNotice(threadId) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ordered.forEach { item ->
                key(item.agentId) {
                    val selected = state.selectedAgentId == item.agentId
                    SubagentTaskCard(
                        graph = graph,
                        threadId = threadId,
                        item = item,
                        stopSupported = stopSupported,
                        selected = selected,
                        onClick = { graph.agent.selectSubagent(threadId, item.agentId) },
                    )
                }
            }
        }
        SubagentPendingAuthorizationCards(
            graph = graph,
            threadId = threadId,
            items = ordered,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SubagentTaskCard(
    graph: AppGraph,
    threadId: String,
    item: SubagentItem,
    stopSupported: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val tone = subagentTone(item)
    val duration = rememberSubagentDuration(item)
    val background = when {
        item.hasPendingAuthorization -> palette.approval.copy(alpha = 0.10f)
        selected -> palette.selected
        else -> palette.low
    }
    Column(
        modifier = Modifier
            .width(228.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SubagentStatusDot(tone, size = 7.dp)
            Text(
                text = item.displayName,
                color = palette.textPrimary,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = subagentStatusLabel(item),
                color = subagentToneColor(tone, palette),
                fontSize = DeskType.caption,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        Text(
            text = "标识 ${item.agentId}",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            fontFamily = MonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subagentFactsText(item, duration),
            color = palette.textMuted,
            fontSize = DeskType.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val detailLine = item.summary?.takeIf { it.isNotBlank() }?.let { "进展 · $it" }
            ?: item.lastTool?.takeIf { it.isNotBlank() }?.let { "最近调用 · $it" }
        if (detailLine != null) {
            Text(
                text = detailLine,
                color = palette.textSecondary,
                fontSize = DeskType.caption,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.running && stopSupported) {
                Text(
                    text = "停止",
                    color = palette.danger,
                    fontSize = DeskType.caption,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { graph.agent.stopSubagent(threadId, item.agentId) }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = if (selected) "当前查看" else "查看对话",
                color = palette.accent,
                fontSize = DeskType.caption,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}