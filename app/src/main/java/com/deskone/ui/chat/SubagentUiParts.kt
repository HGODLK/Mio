package com.deskone.ui.chat

import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.state.SubagentItem
import com.deskone.state.SubagentTone
import com.deskone.state.subagentDurationMs
import com.deskone.state.subagentStatusLabel
import com.deskone.state.subagentTone
import com.deskone.theme.DeskPalette
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.delay

/* 子代理 UI 的共用小部件：状态点、实时耗时与待授权卡片（授权优先）。 */

internal fun subagentToneColor(tone: SubagentTone, palette: DeskPalette): Color = when (tone) {
    SubagentTone.BUSY -> palette.dshAccent
    SubagentTone.OK -> palette.cdp
    SubagentTone.APPROVAL -> palette.approval
    SubagentTone.DANGER -> palette.danger
    SubagentTone.MUTED -> palette.textMuted
}

@Composable
internal fun SubagentStatusDot(tone: SubagentTone, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val pulse = if (!com.deskone.motion.DeskMotionDurationScale.reduceMotion && (tone == SubagentTone.BUSY || tone == SubagentTone.APPROVAL)) {
        rememberInfiniteTransition(label = "任务状态").animateFloat(
            initialValue = 1f, targetValue = 0.5f,
            animationSpec = infiniteRepeatable(tween(880, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "状态点呼吸",
        )
    } else null
    Box(modifier.size(size).graphicsLayer { alpha = pulse?.value ?: 1f }
        .background(subagentToneColor(tone, palette), CircleShape))
}

/** 运行中按真实开始时间实时计时；已结束用上报耗时或起止差，和工具行计时同一口径。 */
@Composable
internal fun rememberSubagentDuration(item: SubagentItem): Long {
    val ticking = item.running && item.startedAtMs > 0L
    val live by produceState(
        initialValue = subagentDurationMs(item, System.currentTimeMillis()),
        item.agentId, item.status, item.startedAtMs, item.endedAtMs, item.durationMs,
    ) {
        if (ticking) {
            while (true) {
                value = subagentDurationMs(item, System.currentTimeMillis())
                delay(500)
            }
        } else {
            value = subagentDurationMs(item, System.currentTimeMillis())
        }
    }
    return live
}

/** 子代理待审批 / 待提问卡片：按传入顺序（授权优先）展示，直接复用主对话的审批与提问卡。 */
@Composable
internal fun SubagentPendingAuthorizationCards(
    graph: AppGraph,
    threadId: String,
    items: List<SubagentItem>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val pending = remember(items) { items.filter { it.hasPendingAuthorization } }
    if (pending.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pending.forEach { item ->
            item.pendingApprovals.forEach { gate ->
                key("sub-approval:${gate.id}") {
                    StageEntrance(threadId, item.agentId, "sub-approval:${gate.id}") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "子代理 · ${item.displayName} · ${subagentStatusLabel(item)}",
                                color = palette.approval,
                                fontSize = DeskType.caption,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            SafetyGateCard(
                                gate = gate,
                                onApprove = { graph.agent.approveGate(threadId, gate.id) },
                                onDeny = { graph.agent.denyGate(threadId, gate.id) },
                            )
                        }
                    }
                }
            }
            item.pendingQuestions.forEach { gate ->
                key("sub-question:${gate.eventId}") {
                    StageEntrance(threadId, item.agentId, "sub-question:${gate.eventId}") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "子代理 · ${item.displayName} · ${subagentStatusLabel(item)}",
                                color = palette.approval,
                                fontSize = DeskType.caption,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            QuestionGateCard(
                                gate = gate,
                                onAnswer = { selected, custom -> graph.agent.answerQuestion(threadId, gate.eventId, selected, custom) },
                                onReject = { graph.agent.rejectQuestion(threadId, gate.eventId) },
                            )
                        }
                    }
                }
            }
        }
    }
}