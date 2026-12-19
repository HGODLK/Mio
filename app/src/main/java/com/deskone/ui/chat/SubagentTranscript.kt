package com.deskone.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.ApprovalBlock
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ErrorBlock
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionBlock
import com.deskone.state.SubagentDetail
import com.deskone.state.SubagentItem
import com.deskone.state.ThreadSubagentState
import com.deskone.state.subagentStatusLabel
import com.deskone.state.subagentTone
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.MarkdownText
import com.deskone.ui.components.WindowGlass

/*
 * 子代理对话视图：只展示当前选中子代理自己的事件折叠结果（实时 lane 事件 + subagent-history 历史页），
 * 与主对话完全分开；支持授权优先卡片、停止、返回主对话与历史向前翻页。
 */

private sealed interface SubagentHistoryUi {
    data object Loading : SubagentHistoryUi
    data class Error(val message: String) : SubagentHistoryUi
    data object LoadOlder : SubagentHistoryUi
    data object Unsupported : SubagentHistoryUi
}

private fun subagentHistoryRow(detail: SubagentDetail?, historySupported: Boolean): SubagentHistoryUi? = when {
    detail == null -> null
    detail.historyLoading -> SubagentHistoryUi.Loading
    detail.historyError != null -> SubagentHistoryUi.Error(detail.historyError)
    detail.historyLoaded && detail.historyHasOlder -> SubagentHistoryUi.LoadOlder
    !historySupported && detail.liveMessages.isEmpty() && detail.savedMessages.isEmpty() -> SubagentHistoryUi.Unsupported
    else -> null
}

@Composable
internal fun SubagentConversation(
    graph: AppGraph,
    thread: ChatThread,
    state: ThreadSubagentState,
    topPadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val item = state.selectedItem ?: return
    val detail = state.detail
    val capsByThread by graph.agent.threadCapabilities.collectAsState()
    val caps = capsByThread[thread.id]
    val stopSupported = caps?.subagents == true
    val historySupported = caps?.subagentHistory == true
    val foldKey = "${thread.id}#subagent:${item.agentId}"

    LaunchedEffect(thread.id, item.agentId, detail?.liveMessages?.isEmpty(), detail?.historyLoaded, detail?.historyLoading, historySupported) {
        val current = detail ?: return@LaunchedEffect
        if (historySupported && current.liveMessages.isEmpty() && !current.historyLoaded && !current.historyLoading) {
            graph.agent.loadSubagentHistory(thread.id, item.agentId, older = false)
        }
    }

    val messages = detail?.messages.orEmpty()
    val foldRevision by ChatStageFoldMemory.revision.collectAsState()
    val built = remember(foldKey, messages, foldRevision, item.running) {
        buildChatListItems(
            messages = messages,
            lastThreadMessageId = null,
            project = null,
            captures = emptyList(),
            historyBar = null,
            threadRunning = item.running,
            overrideOf = { messageId, stageId -> ChatStageFoldMemory.override(foldKey, messageId, stageId) },
            everLiveOf = { messageId, stageId -> ChatStageFoldMemory.everLive(foldKey, messageId, stageId) },
            deliveryLookup = { false },
        )
    }
    val listItems = remember(built.items) {
        built.items.filterNot {
            it is ChatFooterItem || it is ChatDeliveryItem || it is ChatBrowserCapturesItem || it is ChatInterruptedItem
        }
    }
    // 首次打开某个子代理时把已有内容登记为已见，之后新到的消息/阶段才播入场。
    val animationPrimed = remember(foldKey) {
        messages.forEach { message ->
            if (message.role == MessageRole.ASSISTANT) {
                assistantPrimingKeys(message).forEach { key -> ChatAnimationMemory.primeUnits(foldKey, message.id, listOf(key)) }
            }
        }
        true
    }
    if (!animationPrimed) return

    val historyRow = subagentHistoryRow(detail, historySupported)
    val hasPending = item.pendingApprovals.isNotEmpty() || item.pendingQuestions.isNotEmpty()
    val listState = androidx.compose.runtime.key(foldKey) { rememberLazyListState() }
    val saved = remember(foldKey) { ChatScrollMemory.get(foldKey) }
    val ready = listItems.isNotEmpty()
    LaunchedEffect(foldKey, ready) {
        if (!ready) return@LaunchedEffect
        val prefix = 1 + (if (historyRow == null) 0 else 1) + (if (hasPending) 1 else 0)
        val index = listItems.indexOfFirst { it.key == saved?.key }
        when {
            saved == null || saved.follow -> listState.scrollToItem(prefix + listItems.size)
            index >= 0 -> listState.scrollToItem(prefix + index, saved.offset)
            else -> listState.scrollToItem(saved.index, saved.offset)
        }
    }
    androidx.compose.runtime.DisposableEffect(foldKey, listState) {
        onDispose {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            if (first != null) ChatScrollMemory.save(
                foldKey, first.key as? String, listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset, !listState.canScrollForward,
            )
        }
    }
    val emptyHint = when {
        listItems.isNotEmpty() -> null
        detail?.historyLoading == true -> null
        detail?.historyError != null -> null
        historySupported && detail?.historyLoaded != true -> "正在等待子代理记录…"
        else -> "暂无子代理对话记录"
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 960.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = topPadding, bottom = bottomPadding),
        ) {
            item(key = "sub-header:${thread.id}:${item.agentId}") {
                SubagentDetailHeader(
                    graph = graph,
                    threadId = thread.id,
                    item = item,
                    stopSupported = stopSupported,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
            }
            if (hasPending) {
                item(key = "sub-pending:${thread.id}:${item.agentId}") {
                    SubagentPendingAuthorizationCards(
                        graph = graph,
                        threadId = thread.id,
                        items = listOf(item),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    )
                }
            }
            if (historyRow != null) {
                item(key = "sub-history:${thread.id}:${item.agentId}") {
                    SubagentHistoryRow(
                        row = historyRow,
                        onLoadOlder = { graph.agent.loadSubagentHistory(thread.id, item.agentId, older = true) },
                        onRetry = { graph.agent.loadSubagentHistory(thread.id, item.agentId, older = detail?.historyLoaded == true) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    )
                }
            }
            if (emptyHint != null) {
                item(key = "sub-empty:${thread.id}:${item.agentId}") {
                    Text(
                        text = emptyHint,
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    )
                }
            }
            items(listItems, key = { it.key }) { chatItem ->
                SubagentChatItemView(
                    graph = graph,
                    threadId = thread.id,
                    foldKey = foldKey,
                    item = chatItem,
                    modifier = Modifier.fillMaxWidth().padding(top = chatItem.topGap),
                )
            }
        }
    }
}

@Composable
internal fun SubagentDetailHeader(
    graph: AppGraph,
    threadId: String,
    item: SubagentItem,
    stopSupported: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val tone = subagentTone(item)
    val duration = rememberSubagentDuration(item)
    Column(
        modifier = modifier.clip(RoundedCornerShape(14.dp)).background(palette.low).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SubagentStatusDot(tone, size = 8.dp)
            Text(
                text = item.displayName,
                color = palette.textPrimary,
                fontSize = DeskType.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.running && stopSupported) {
                Text(
                    text = "停止",
                    color = palette.danger,
                    fontSize = DeskType.detail,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { graph.agent.stopSubagent(threadId, item.agentId) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Text(
                text = "返回主对话",
                color = palette.accent,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { graph.agent.selectSubagent(threadId, null) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = subagentStatusLabel(item),
                color = subagentToneColor(tone, palette),
                fontSize = DeskType.caption,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text = subagentFactsText(item, duration),
                color = palette.textMuted,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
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
        val meta = listOfNotNull(
            item.kind?.takeIf { it.isNotBlank() }?.let { "类型 $it" },
            item.model?.takeIf { it.isNotBlank() }?.let { "模型 $it" },
            if (item.background) "后台运行" else null,
            "层级 ${item.depth}",
        )
        Text(
            text = meta.joinToString(" · "),
            color = palette.textMuted,
            fontSize = DeskType.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        item.summary?.takeIf { it.isNotBlank() }?.let { summary ->
            Text(
                text = summary,
                color = palette.textSecondary,
                fontSize = DeskType.detail,
                lineHeight = 20.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        item.lastTool?.takeIf { it.isNotBlank() }?.let { tool ->
            Text("最近调用 · $tool", color = palette.textMuted, fontSize = DeskType.caption)
        }
    }
}

@Composable
private fun SubagentHistoryRow(
    row: SubagentHistoryUi,
    onLoadOlder: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    when (row) {
        SubagentHistoryUi.Loading -> Row(
            modifier = modifier.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
            Text("正在加载子代理记录…", color = palette.textMuted, fontSize = DeskType.caption)
        }
        is SubagentHistoryUi.Error -> Text(
            text = "加载子代理记录失败：${row.message}（点击重试）",
            color = palette.approval,
            fontSize = DeskType.caption,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onRetry).padding(vertical = 6.dp),
        )
        SubagentHistoryUi.LoadOlder -> Row(
            modifier = modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onLoadOlder).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(Icons.Rounded.ArrowUpward, contentDescription = null, tint = palette.accent, modifier = Modifier.size(14.dp))
            Text("加载更早的子代理记录", color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
        }
        SubagentHistoryUi.Unsupported -> Text(
            text = "当前 Agent 不支持读取子代理历史，仅显示实时事件",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            modifier = modifier.padding(vertical = 6.dp),
        )
    }
}

@Composable
private fun SubagentChatItemView(
    graph: AppGraph,
    threadId: String,
    foldKey: String,
    item: ChatItem,
    modifier: Modifier = Modifier,
) {
    val messageId = item.messageId.orEmpty()
    val stableKey = when (item) {
        is ChatUserItem -> "u:${item.messageId}"
        is ChatAssistantGalleryItem -> AssistantGalleryUnitKey
        is ChatStageHeaderItem -> item.headerKey
        is ChatStageReasoningItem -> item.block.id
        is ChatStageToolGroupItem -> item.groupId
        is ChatStageReportItem -> item.block.id
        is ChatStageCardItem -> item.block.id
        else -> item.key
    }
    StageEntrance(foldKey, messageId, stableKey, modifier = modifier) {
        when (item) {
            is ChatUserItem -> SubagentUserBubble(item.message)
            is ChatAssistantGalleryItem -> SentGallery(graph, threadId, item.imageIds, true)
            is ChatStageHeaderItem -> TurnProcessToggleRow(
                reasoningCount = item.reasoningCount,
                toolCount = item.toolCount,
                running = item.running,
                expanded = item.expanded,
                onToggle = { ChatStageFoldMemory.setOverride(foldKey, item.messageId, item.stageId, !item.expanded) },
            )
            is ChatStageReasoningItem -> ReasoningBlockRow(item.block)
            is ChatStageToolGroupItem -> ToolGroupRow(
                groupId = item.groupId,
                tools = item.tools,
                gate = item.gate,
                projectName = "",
                onOpenFile = null,
                onApprove = { gateId -> graph.agent.approveGate(threadId, gateId) },
                onDeny = { gateId -> graph.agent.denyGate(threadId, gateId) },
            )
            is ChatStageReportItem -> SelectionContainer {
                MarkdownText(
                    source = item.block.text,
                    modifier = Modifier.fillMaxWidth(),
                    streaming = item.streaming,
                    onOpenLink = {},
                    imageLoader = { path -> graph.workspace.readBytes(path) },
                )
            }
            is ChatStageCardItem -> SubagentStageCard(graph, threadId, item.block)
            else -> Unit
        }
    }
}

@Composable
private fun SubagentStageCard(graph: AppGraph, threadId: String, block: MessageContentBlock) {
    when (block) {
        is ApprovalBlock -> SafetyGateCard(
            gate = block.gate,
            onApprove = { graph.agent.approveGate(threadId, block.gate.id) },
            onDeny = { graph.agent.denyGate(threadId, block.gate.id) },
        )
        is QuestionBlock -> QuestionGateCard(
            gate = block.gate,
            onAnswer = { selected, custom -> graph.agent.answerQuestion(threadId, block.gate.eventId, selected, custom) },
            onReject = { graph.agent.rejectQuestion(threadId, block.gate.eventId) },
        )
        is ErrorBlock -> SubagentErrorCard(block.message)
        else -> Unit
    }
}

@Composable
private fun SubagentErrorCard(message: String) {
    val palette = LocalDeskPalette.current
    val friendly = remember(message) { ErrorMessages.explain(message) }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.diffDelBg).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(friendly.title, color = palette.danger, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        if (friendly.detail.isNotBlank()) Text(friendly.detail, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
    }
}

@Composable
private fun SubagentUserBubble(message: ChatMessage) {
    val palette = LocalDeskPalette.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = palette.high,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, palette.subtle),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            SelectionContainer {
                Text(
                    text = message.content,
                    color = palette.textPrimary,
                    fontSize = DeskType.reading,
                    lineHeight = 24.sp,
                    modifier = Modifier.widthIn(max = 560.dp).padding(horizontal = 15.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/** 子代理视图底部只读提示：说明这里不是主对话，并提供随手返回主对话的入口。 */
@Composable
internal fun SubagentReadOnlyBar(graph: AppGraph, threadId: String, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    WindowGlass(shape = RoundedCornerShape(18.dp), modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "正在查看子代理对话（只读）",
                color = palette.textSecondary,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "返回主对话",
                color = palette.accent,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { graph.agent.selectSubagent(threadId, null) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}