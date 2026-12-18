package com.deskone.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.TurnStatsCalculator
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.MarkdownText
import kotlinx.coroutines.launch
import com.deskone.theme.DeskType

@Composable
fun ChatMessageList(
    graph: AppGraph,
    thread: ChatThread,
    projectName: String,
    onOpenCode: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val listState = rememberLazyListState()
    val messages = thread.messages
    val last = messages.lastOrNull()
    val summary = remember(messages) { TurnStatsCalculator.summarize(messages) }
    val scope = rememberCoroutineScope()
    val activeTurnIndex by remember(summary) {
        derivedStateOf {
            val firstVisible = listState.firstVisibleItemIndex
            summary.turns.lastOrNull { it.startMessageIndex <= firstVisible }?.index ?: 0
        }
    }
    // 只在停在底部时跟随新内容；手动往上翻就不再拽回去，等你自己回到底部或点"回到底部"。
    var follow by remember(thread.id) { mutableStateOf(true) }
    var autoScrolling by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, canForward) ->
                if (scrolling && !autoScrolling) follow = !canForward
                else if (!scrolling && !canForward) follow = true
            }
    }
    suspend fun jumpToBottom(animated: Boolean) {
        if (messages.isEmpty()) return
        autoScrolling = true
        try {
            val lastIndex = listState.layoutInfo.totalItemsCount - 1
            if (lastIndex < 0) return
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            if (lastVisible < lastIndex) {
                if (animated) listState.animateScrollToItem(lastIndex) else listState.scrollToItem(lastIndex)
            }
            listState.scrollBy(BOTTOM_OVERSCROLL_PX)
        } finally {
            autoScrolling = false
        }
    }
    LaunchedEffect(last?.id, last?.content, last?.thinking, last?.toolCalls?.size, last?.safetyGate?.status, messages.size) {
        if (follow) jumpToBottom(animated = false)
    }
    val showJumpButton by remember(thread.id) { derivedStateOf { !follow && listState.canScrollForward } }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
        items(messages, key = { it.id }) { message ->
            if (message.role == MessageRole.USER) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Surface(
                        color = palette.high,
                        shape = RoundedCornerShape(20.dp),
                        border = null,
                    ) {
                        SelectionContainer {
                            Text(
                                text = message.content,
                                color = palette.textPrimary,
                                fontSize = DeskType.reading,
                                lineHeight = 24.sp,
                                modifier = Modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            } else {
                AssistantMessage(graph, thread, message, projectName, onOpenCode)
            }
        }
        }
        TurnStatsRail(
            summary = summary,
            activeTurnIndex = activeTurnIndex,
            onSelectTurn = { turn ->
                follow = false
                scope.launch { listState.animateScrollToItem(turn.startMessageIndex) }
            },
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 2.dp, top = 4.dp, bottom = 4.dp),
        )
        AnimatedVisibility(
            visible = showJumpButton,
            enter = fadeIn(deskTween(180)) + slideInVertically(deskTween(180)) { it / 3 },
            exit = fadeOut(deskTween(140)) + slideOutVertically(deskTween(140)) { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(palette.high)
                    .clickable {
                        follow = true
                        scope.launch { jumpToBottom(animated = true) }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.ArrowDownward, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                Text("回到底部", color = palette.textSecondary, fontSize = DeskType.detail)
            }
        }
    }
}

/** 追底时一次多滚一些，LazyColumn 会停在真正的底部。 */
private const val BOTTOM_OVERSCROLL_PX = 100_000f

@Composable
private fun AssistantMessage(graph: AppGraph, thread: ChatThread, message: ChatMessage, projectName: String, onOpenCode: (String) -> Unit) {
    val palette = LocalDeskPalette.current
    val hasProcess = message.thinking.isNotEmpty() || message.thinkingRunning || message.toolCalls.isNotEmpty()
    Column(Modifier.fillMaxWidth()) {
        // 信息层级：用时 → 思考 → 工具调用 → 写入确认 → 正文 → 模型名。
        if (hasProcess && !message.streaming) {
            TurnDurationLine(message.durationMs)
            Spacer(Modifier.height(4.dp))
        }
        if (message.thinking.isNotEmpty() || message.thinkingRunning) ThinkingRow(message)
        ToolActivity(
            messageId = message.id,
            tools = message.toolCalls,
            projectName = projectName,
            onOpenCode = onOpenCode,
        )
        message.safetyGate?.let { gate ->
            Spacer(Modifier.height(6.dp))
            SafetyGateCard(
                gate = gate,
                onApprove = { if (thread.backend == com.deskone.core.model.AgentBackend.DSH) graph.chat.approveGate(gate.id) else graph.agent.approveGate(thread.id, gate.id) },
                onDeny = { if (thread.backend == com.deskone.core.model.AgentBackend.DSH) graph.chat.denyGate(gate.id) else graph.agent.denyGate(thread.id, gate.id) },
            )
        }
        message.questionGate?.let { gate ->
            Spacer(Modifier.height(6.dp))
            QuestionGateCard(
                gate = gate,
                onAnswer = { selected, custom -> if (thread.backend == com.deskone.core.model.AgentBackend.DSH) graph.chat.answerQuestion(gate.eventId, selected, custom) else graph.agent.answerQuestion(thread.id, gate.eventId, selected, custom) },
                onReject = { if (thread.backend == com.deskone.core.model.AgentBackend.DSH) graph.chat.rejectQuestion(gate.eventId) else graph.agent.rejectQuestion(thread.id, gate.eventId) },
            )
        }
        if (message.content.isNotBlank()) {
            if (hasProcess) Spacer(Modifier.height(10.dp))
            SelectionContainer {
                MarkdownText(source = message.content, modifier = Modifier.fillMaxWidth())
            }
        } else if (message.streaming && message.toolCalls.isEmpty() && !message.thinkingRunning) {
            Text("正在等待回复…", color = palette.textMuted, fontSize = DeskType.detail)
        }
        message.error?.let { error ->
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.diffDelBg)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text("请求失败", color = palette.danger, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(error, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
            }
        }
        if (message.modelId.isNotBlank() && !message.streaming && message.error == null) {
            Spacer(Modifier.height(8.dp))
            Text(message.modelId, color = palette.textMuted, fontSize = DeskType.caption)
        }
    }
}
