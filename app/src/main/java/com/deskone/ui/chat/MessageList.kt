package com.deskone.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import com.deskone.core.model.ModelLabels
import com.deskone.core.model.QuestionBlock
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallStatus
import com.deskone.core.model.TurnStatsCalculator
import com.deskone.core.model.legacyMessageBlocks
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.MarkdownText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val BOTTOM_SCROLL_OFFSET = 100_000

@Composable
fun ChatMessageList(
    graph: AppGraph,
    thread: ChatThread,
    projectName: String,
    topPadding: Dp = 16.dp,
    bottomPadding: Dp = 32.dp,
    onOpenFile: (String) -> Unit,
    onRevealFile: (String) -> Unit,
    onEditUser: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val messages = thread.messages
    val providers by graph.providers.providers.collectAsState()
    val modelNames = remember(providers) {
        providers.flatMap { it.models }.associate { it.id.trim() to it.displayName.ifBlank { ModelLabels.pretty(it.id) } }
    }
    val animationMemoryReady = remember(thread.id) { ChatAnimationMemory.prime(thread.id, messages.map { it.id }) }
    if (!animationMemoryReady) return
    val shell by graph.shell.state.collectAsState()
    val target = shell.messageTarget?.takeIf { it.threadId == thread.id }
    val initialHit = remember(thread.id) {
        target?.let { hit -> messages.indexOfFirst { it.id == hit.messageId }.takeIf { it >= 0 } }
    }
    val saved = remember(thread.id) { ChatScrollMemory.get(thread.id) }
    val listState = remember(thread.id) {
        if (initialHit != null) LazyListState(initialHit, 0)
        else LazyListState(saved?.index ?: 0, saved?.offset ?: 0)
    }
    val scope = rememberCoroutineScope()
    var follow by remember(thread.id) { mutableStateOf(initialHit == null && (saved?.follow ?: true)) }
    val latestMessages by rememberUpdatedState(messages)
    val autoScrolling = remember(thread.id) { mutableStateOf(false) }
    val followJob = remember(thread.id) { arrayOfNulls<Job>(1) }
    fun cancelScroll() {
        followJob[0]?.cancel()
        followJob[0] = null
    }
    fun scrollToBottom(animated: Boolean) {
        val lastIndex = latestMessages.lastIndex
        if (lastIndex < 0) return
        cancelScroll()
        followJob[0] = scope.launch {
            autoScrolling.value = true
            try {
                if (animated) listState.animateScrollToItem(lastIndex, BOTTOM_SCROLL_OFFSET)
                else listState.scrollToItem(lastIndex, BOTTOM_SCROLL_OFFSET)
            } finally {
                autoScrolling.value = false
            }
        }
    }
    DisposableEffect(thread.id, listState) {
        onDispose {
            cancelScroll()
            ChatScrollMemory.save(thread.id, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, follow)
        }
    }
    // 只由这一处滚动状态处理用户意图：上滑即停止跟随，程序动画不回写用户选择。
    LaunchedEffect(listState, thread.id) {
        var manualScroll = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !autoScrolling.value) {
                manualScroll = true
                follow = false
            } else if (!scrolling && manualScroll) {
                manualScroll = false
                follow = !listState.canScrollForward
            }
        }
    }
    val runningThreads by graph.agent.runningThreads.collectAsState()
    val last = messages.lastOrNull()
    val hasLiveBlock = last?.blocks?.any {
        (it is ReasoningBlock && it.running) || (it is ToolCallBlock && it.tool.status == ToolCallStatus.RUNNING)
    } == true
    val waiting = thread.id in runningThreads && last?.streaming != true && !hasLiveBlock
    val contentSignal = listOf(
        last?.id, last?.content?.length, last?.thinking?.length, last?.blocks?.size,
        last?.blocks?.lastOrNull()?.let(::blockFingerprint), last?.toolCalls?.lastOrNull()?.result?.length,
        last?.sendState, waiting,
    ).joinToString("|")
    LaunchedEffect(contentSignal, messages.size, thread.id) {
        // 从搜索结果继续发言时恢复跟随，异步排版暂时填不满屏幕时则保留定位。
        if (last?.sendState == SendState.SENDING && target == null) follow = true
        if (follow && messages.isNotEmpty()) {
            withFrameNanos { }
            if (follow) scrollToBottom(animated = false)
        }
    }
    // 异步排版和分栏缩放会改变尾条高度，用户上翻时停止追底。
    LaunchedEffect(listState, thread.id) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val tail = layout.visibleItemsInfo.lastOrNull()
            Triple(layout.viewportSize.height, layout.afterContentPadding, tail?.size)
        }.collect {
            if (follow && !listState.isScrollInProgress && listState.canScrollForward) {
                withFrameNanos { }
                if (follow && !listState.isScrollInProgress) scrollToBottom(animated = false)
            }
        }
    }
    LaunchedEffect(target, thread.id) {
        if (target != null) {
            val index = messages.indexOfFirst { it.id == target.messageId }
            if (index >= 0) {
                follow = false
                cancelScroll()
                listState.scrollToItem(index)
            }
            graph.shell.clearTarget(target)
        }
    }
    val showJumpButton by remember(thread.id) { derivedStateOf { !follow && listState.canScrollForward } }
    val totalItems = messages.size + if (waiting) 1 else 0
    val jumpDescription = if (totalItems == 0) "" else "回到底部"

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.align(Alignment.Center).widthIn(max = 960.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = topPadding, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(
                items = messages,
                key = { it.id },
                contentType = { message -> if (message.role == MessageRole.USER) "user-message" else "assistant-message" },
            ) { message ->
                val isNew = remember(thread.id, message.id) { ChatAnimationMemory.isNew(thread.id, message.id) }
                if (message.role == MessageRole.USER) {
                    UserMessageRow(
                        graph = graph,
                        thread = thread,
                        message = message,
                        isNew = isNew,
                        onEdit = { onEditUser(message.content) },
                    )
                } else {
                    AssistantMessageRow(
                        graph = graph,
                        thread = thread,
                        message = message,
                        projectName = projectName,
                        modelNames = modelNames,
                        isNew = isNew,
                        onOpenFile = onOpenFile,
                        onRevealFile = onRevealFile,
                    )
                }
            }
            if (waiting) {
                item(key = "waiting-indicator", contentType = "running-status") {
                    RunningStatusRow()
                }
            }
        }
        AnimatedVisibility(
            visible = showJumpButton,
            enter = fadeIn(deskTween(180)) + slideInVertically(deskTween(180)) { it / 3 },
            exit = fadeOut(deskTween(140)) + slideOutVertically(deskTween(140)) { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = (bottomPadding - 6.dp).coerceAtLeast(12.dp)),
        ) {
            Surface(
                shape = RoundedCornerShape(99.dp), color = palette.high,
                border = BorderStroke(1.dp, palette.subtle), shadowElevation = 4.dp,
                modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable {
                    follow = true
                    scrollToBottom(animated = true)
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                    Text("回到底部", color = palette.textSecondary, fontSize = DeskType.detail)
                }
            }
        }
    }
}

private fun blockFingerprint(block: MessageContentBlock): String = when (block) {
    is ReasoningBlock -> "r:${block.id}:${block.text.length}:${block.running}:${block.durationMs}"
    is TextBlock -> "t:${block.id}:${block.text.length}"
    is ToolCallBlock -> "c:${block.tool.id}:${block.tool.status}:${block.tool.result.length}:${block.tool.argumentsJson.length}:${block.tool.durationMs}"
    is ApprovalBlock -> "a:${block.gate.status}"
    is QuestionBlock -> "q:${block.gate.eventId}"
    is ErrorBlock -> "e:${block.message.length}"
}

@Composable
private fun UserMessageRow(
    graph: AppGraph,
    thread: ChatThread,
    message: ChatMessage,
    isNew: Boolean,
    onEdit: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val progress = remember(message.id) { Animatable(if (isNew) 0f else 1f) }
    LaunchedEffect(isNew, message.id) {
        if (isNew) progress.animateTo(1f, deskTween(260))
    }
    Column(
        modifier = Modifier.fillMaxWidth().graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            alpha = p
            translationY = (1f - p) * 10.dp.toPx()
            scaleX = 0.985f + 0.015f * p
            scaleY = scaleX
        },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(color = palette.high, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, palette.subtle)) {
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
        when (message.sendState) {
            SendState.SENDING -> Text("正在提交…", color = palette.textMuted, fontSize = DeskType.caption)
            SendState.ACCEPTED -> Text("已受理，等待主机确认", color = palette.textMuted, fontSize = DeskType.caption)
            SendState.FAILED, SendState.UNKNOWN -> {
                val color = if (message.sendState == SendState.FAILED) palette.danger else palette.approval
                message.error?.takeIf { it.isNotBlank() }?.let { error ->
                    Text(
                        text = error, color = color, fontSize = DeskType.caption, lineHeight = 18.sp,
                        textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 560.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    MessageTextAction("重试", accent = true) { graph.agent.retrySend(thread.id, message.id) }
                    MessageTextAction("编辑后重发", accent = true, onClick = onEdit)
                }
            }
            SendState.SENT -> MessageActionIconBar(
                copyText = message.content,
                copyDescription = "复制消息",
                onEdit = { editPrompt(graph, thread, message) },
                onBranch = { branchConversation(graph, thread, message.id) },
            )
        }
    }
}

@Composable
private fun AssistantMessageRow(
    graph: AppGraph,
    thread: ChatThread,
    message: ChatMessage,
    projectName: String,
    modelNames: Map<String, String>,
    isNew: Boolean,
    onOpenFile: (String) -> Unit,
    onRevealFile: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val progress = remember(message.id) { Animatable(if (isNew) 0f else 1f) }
    LaunchedEffect(isNew, message.id) {
        if (isNew) progress.animateTo(1f, deskTween(280))
    }
    val baseBlocks = remember(message.id, message.blocks, message.content, message.thinking, message.toolCalls, message.safetyGate, message.questionGate, message.error) {
        val base = if (message.blocks.isNotEmpty()) message.blocks else legacyMessageBlocks(message)
        buildList {
            addAll(base)
            if (base.none { it is ApprovalBlock }) message.safetyGate?.let { add(ApprovalBlock("gate:${it.id}", it)) }
            if (base.none { it is QuestionBlock }) message.questionGate?.let { add(QuestionBlock("question:${it.eventId}", it)) }
            if (base.none { it is ErrorBlock }) message.error?.let { add(ErrorBlock("error:${message.id}", it)) }
        }
    }
    val inlineGate = if (baseBlocks.none { it is ApprovalBlock }) message.safetyGate else null
    val modelLabel = remember(message.modelId, modelNames) { ModelLabels.display(message.modelId, modelNames) }
    val hasReasoningRunning = baseBlocks.any { it is ReasoningBlock && it.running }
    val hasToolRunning = baseBlocks.any { it is ToolCallBlock && it.tool.status == ToolCallStatus.RUNNING }
    val hasToolAttention = baseBlocks.any {
        it is ToolCallBlock && (it.tool.status == ToolCallStatus.WAITING_APPROVAL || it.tool.status == ToolCallStatus.FAILED)
    }
    val reasoningCount = baseBlocks.count { it is ReasoningBlock }
    val toolCount = baseBlocks.count { it is ToolCallBlock }
    val hasProcess = reasoningCount + toolCount > 0
    val processRunning = hasReasoningRunning || hasToolRunning
    var processExpandedOverride by remember(message.id) { mutableStateOf<Boolean?>(null) }
    val showLive by remember(message.id, hasProcess) { mutableStateOf(message.streaming || processRunning) }
    val processExpanded = processExpandedOverride ?: (message.interrupted || showLive || hasToolAttention || reasoningCount + toolCount <= 1 ||
        baseBlocks.any { it is ToolCallBlock && (it.tool.name == "subagent" || it.tool.isViewedImage()) })
    val hasText = baseBlocks.any { it is TextBlock && it.text.isNotBlank() }
    val replyCopyText = remember(baseBlocks, message.content) {
        baseBlocks.filterIsInstance<TextBlock>().map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n")
            .ifBlank { message.content }
    }
    var rawErrorExpanded by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            alpha = p
            translationY = (1f - p) * 6.dp.toPx()
        },
    ) {
        if (hasProcess) {
            TurnProcessToggleRow(
                reasoningCount = reasoningCount,
                toolCount = toolCount,
                running = processRunning,
                expanded = processExpanded,
                onToggle = { processExpandedOverride = !processExpanded },
            )
            Spacer(Modifier.height(if (processExpanded) 6.dp else 8.dp))
        }
        var index = 0
        while (index < baseBlocks.size) {
            val block = baseBlocks[index]
            when (block) {
                is ReasoningBlock -> key(block.id) {
                    ProcessReveal(processExpanded, isNew) {
                        ReasoningBlockRow(block)
                        Spacer(Modifier.height(4.dp))
                    }
                }
                is TextBlock -> key(block.id) {
                    if (block.text.isNotBlank()) {
                        SelectionContainer {
                            MarkdownText(
                                source = block.text,
                                modifier = Modifier.fillMaxWidth(),
                                streaming = message.streaming && index == baseBlocks.lastIndex,
                                onOpenLink = onOpenFile,
                                imageLoader = { path -> graph.workspace.readBytes(path) },
                            )
                        }
                    }
                }
                is ToolCallBlock -> {
                    val tools = ArrayList<com.deskone.core.model.ToolCallState>()
                    val images = block.tool.isViewedImage()
                    while (index < baseBlocks.size && baseBlocks[index] is ToolCallBlock) {
                        val next = (baseBlocks[index] as ToolCallBlock).tool
                        if (next.isViewedImage() != images) break
                        tools += next
                        index++
                    }
                    val groupId = "tools:${tools.first().id}"
                    key(groupId) {
                        ProcessReveal(processExpanded, isNew) {
                            if (images) ViewedImages(graph, thread.id, tools)
                            else ToolGroupRow(
                                groupId = groupId,
                                tools = tools,
                                gate = inlineGate?.takeIf { gate -> tools.any { it.id == gate.toolCallId } || gate.toolCallId.isBlank() },
                                projectName = projectName,
                                onOpenFile = onOpenFile,
                                onApprove = { graph.agent.approveGate(thread.id, it) },
                                onDeny = { graph.agent.denyGate(thread.id, it) },
                            )
                        }
                    }
                    continue
                }
                is ApprovalBlock -> key(block.id) {
                    Spacer(Modifier.height(4.dp))
                    SafetyGateCard(
                        gate = block.gate,
                        onApprove = { graph.agent.approveGate(thread.id, block.gate.id) },
                        onDeny = { graph.agent.denyGate(thread.id, block.gate.id) },
                    )
                }
                is QuestionBlock -> key(block.id) {
                    Spacer(Modifier.height(4.dp))
                    QuestionGateCard(
                        gate = block.gate,
                        onAnswer = { selected, custom -> graph.agent.answerQuestion(thread.id, block.gate.eventId, selected, custom) },
                        onReject = { graph.agent.rejectQuestion(thread.id, block.gate.eventId) },
                    )
                }
                is ErrorBlock -> key(block.id) {
                    val friendly = remember(block.message) { ErrorMessages.explain(block.message) }
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.diffDelBg).padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(friendly.title, color = palette.danger, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                        if (friendly.detail.isNotBlank()) Text(friendly.detail, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
                        if (block.message.isNotBlank() && block.message != friendly.detail) {
                            if (rawErrorExpanded) {
                                SelectionContainer {
                                    Text(block.message, color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp, fontFamily = MonoFamily)
                                }
                            }
                            MessageTextAction(if (rawErrorExpanded) "收起原始错误" else "查看原始错误") { rawErrorExpanded = !rawErrorExpanded }
                        }
                    }
                }
            }
            index++
        }
        if (message.interrupted && thread.messages.lastOrNull()?.id == message.id) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("已中断", color = palette.textMuted, fontSize = DeskType.caption)
                MessageTextAction("继续生成", accent = true) {
                    graph.agent.send(thread.id, "请从上次中断处继续，保留已完成的内容，不要重复输出或重复执行已完成的操作。")
                }
            }
        }
        if (!hasText && !hasReasoningRunning && !hasToolRunning && message.streaming) {
            Text("正在等待回复…", color = palette.textMuted, fontSize = DeskType.detail)
        }
        if (!message.streaming) FileDeliverySection(graph, thread, message, onOpenFile, onRevealFile)
        if (!message.streaming) {
            val tokenText = if (message.inputTokens != null || message.outputTokens != null) {
                "输入 ${message.inputTokens ?: 0} · 输出 ${message.outputTokens ?: 0} tokens"
            } else null
            val meta = listOfNotNull(modelLabel.takeIf { it.isNotBlank() }, tokenText).joinToString(" · ")
            if (replyCopyText.isNotBlank() || meta.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MessageActionIconBar(
                        copyText = replyCopyText,
                        copyDescription = "复制回复",
                        onBranch = { branchConversation(graph, thread, message.id) },
                    )
                    Spacer(Modifier.weight(1f))
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            color = palette.textMuted,
                            fontSize = DeskType.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageTextAction(text: String, accent: Boolean = false, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = if (accent) palette.accent else palette.textMuted,
        fontSize = DeskType.caption,
        fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 4.dp),
    )
}

/** 只在等待真正开始时出现的轻量运行提示，不是假进度；到达首个思考或工具后自动让位。 */
@Composable
private fun RunningStatusRow() {
    val palette = LocalDeskPalette.current
    val pulse = remember { Animatable(0.35f) }
    LaunchedEffect(Unit) {
        while (true) {
            pulse.animateTo(1f, deskTween(900))
            pulse.animateTo(0.35f, deskTween(900))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(6.dp).graphicsLayer { alpha = pulse.value }.clip(RoundedCornerShape(99.dp)).background(palette.accent))
        Text("Agent 正在处理…", color = palette.textMuted, fontSize = DeskType.detail)
    }
}
