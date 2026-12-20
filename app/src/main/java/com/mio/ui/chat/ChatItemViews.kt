package com.mio.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.core.model.ApprovalBlock
import com.mio.core.model.ChatMessage
import com.mio.core.model.ErrorAction
import com.mio.core.model.ErrorBlock
import com.mio.core.model.MessageContentBlock
import com.mio.core.model.MessageRole
import com.mio.core.model.QuestionBlock
import com.mio.core.model.SendState
import com.mio.motion.deskTween
import com.mio.state.SettingsSection
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.MarkdownText

/** 用户消息左侧加载圆的固定占位边长：始终预留，圆出现/消失都不改变气泡宽度与位置。 */
private val PendingIndicatorSlot = 18.dp

/**
 * 列表 item 渲染所需的稳定动作集合：同一会话内实例保持不变（回调内部读取最新的上层 lambda），
 * 这样 item 参数稳定，未变化的阶段 / 块在流式增量时可以被 Compose 跳过重组。
 */
@Stable
internal class ChatItemActions(
    val foldScope: kotlinx.coroutines.CoroutineScope,
    val graph: AppGraph,
    val threadId: String,
    val projectId: String,
    val projectName: String,
    private val openFileLatest: (String) -> Unit,
    private val revealFileLatest: (String) -> Unit,
    private val editUserLatest: (String) -> Unit,
) {
    fun openFile(path: String) = openFileLatest(path)
    fun revealFile(path: String) = revealFileLatest(path)
    fun editFailedUserMessage(content: String) = editUserLatest(content)

    fun approve(gateId: String) { graph.agent.approveGate(threadId, gateId) }
    fun deny(gateId: String) { graph.agent.denyGate(threadId, gateId) }
    fun answerQuestion(eventId: String, selected: List<String>, custom: String?) {
        graph.agent.answerQuestion(threadId, eventId, selected, custom)
    }
    fun rejectQuestion(eventId: String) { graph.agent.rejectQuestion(threadId, eventId) }
    fun retrySend(messageId: String) { graph.agent.retrySend(threadId, messageId) }
    fun startEdit(messageId: String) { graph.agent.startEdit(threadId, messageId, graph.shell::showToast) }

    fun quickRetry(messageId: String) {
        val messages = graph.threads.thread(threadId)?.messages ?: return
        val latest = messages.indexOfLast { it.role == MessageRole.USER }
        val user = messages.getOrNull(latest)
        if (user == null || messages.indexOfLast { it.id == messageId } < latest ||
            user.sendState !in setOf(SendState.FAILED, SendState.UNKNOWN)
        ) {
            graph.shell.showToast("当前没有可重试的消息")
            return
        }
        if (!graph.agent.retrySend(threadId, user.id)) graph.shell.showToast("当前无法重试，请稍候")
    }

    fun openModelSettings() { graph.shell.openSettings(SettingsSection.MODELS) }
    fun restartRuntime() { graph.restartIdleHost() }
    fun openRuntimeLogs() { graph.shell.openRuntimeLogs() }
    fun branch(messageId: String) { graph.agent.branchFromMessage(threadId, messageId, graph.shell::showToast) }

    fun continueGeneration() {
        graph.agent.send(threadId, "请从上次中断处继续，保留已完成的内容，不要重复输出或重复执行已完成的操作。")
    }
}

/** 创建并记住当前会话的 item 动作集合；上层 lambda 通过 rememberUpdatedState 读取最新值，不导致动作实例重建。 */
@Composable
internal fun rememberChatItemActions(
    graph: AppGraph,
    threadId: String,
    projectId: String,
    projectName: String,
    onOpenFile: (String) -> Unit,
    onRevealFile: (String) -> Unit,
    onEditUser: (String) -> Unit,
): ChatItemActions {
    val foldScope = androidx.compose.runtime.rememberCoroutineScope()
    val openFile = rememberUpdatedState(onOpenFile)
    val revealFile = rememberUpdatedState(onRevealFile)
    val editUser = rememberUpdatedState(onEditUser)
    return remember(graph, threadId, projectId, projectName) {
        ChatItemActions(
            foldScope = foldScope,
            graph = graph,
            threadId = threadId,
            projectId = projectId,
            projectName = projectName,
            openFileLatest = { path -> openFile.value(path) },
            revealFileLatest = { path -> revealFile.value(path) },
            editUserLatest = { content -> editUser.value(content) },
        )
    }
}

/**
 * 单个 LazyColumn item 的渲染入口：只接收不可变 item 与稳定动作集合，未变化的 item 不重组。
 * 新阶段头 / 新块首次出现仍走 StageEntrance（淡入 + 位移，按稳定 key 只播一次，流式增量不重播）。
 */
@Composable
internal fun ChatItemView(
    item: ChatItem,
    actions: ChatItemActions,
    onLoadOlder: () -> Unit,
    modifier: Modifier = Modifier,
    highlight: ChatItemHighlight? = null,
) {
    FoldedUnit(item, modifier) {
        // 目录 / 搜索定位后只对目标消息画一次浅底高亮，不改变任何布局与滚动。
        val highlightTarget = highlight?.messageId
        ChatLocateHighlight(
            active = highlightTarget != null && highlightTarget == item.messageId,
            tick = highlight?.tick ?: 0,
        ) {
            val id = item.messageId
            if (id != null && !item.builtInEntrance) {
                StageEntrance(actions.threadId, id, item.key) { ItemContent(item, actions, onLoadOlder) }
            } else ItemContent(item, actions, onLoadOlder)
        }
    }
}

/** 单个 item 的内容分支；由 [ChatItemView] 外层统一负责定位高亮。 */
@Composable
private fun ItemContent(item: ChatItem, actions: ChatItemActions, onLoadOlder: () -> Unit) {
    when (item) {
            is ChatHistoryHeaderItem -> HistoryHeaderRow(ui = item.ui, onLoadOlder = onLoadOlder)
            is ChatUserItem -> UserMessageItemView(item = item, actions = actions)
            is ChatAssistantGalleryItem -> StageEntrance(actions.threadId, item.messageId, AssistantGalleryUnitKey) {
                SentGallery(actions.graph, actions.threadId, item.imageIds, true)
            }
            is ChatStageHeaderItem -> StageEntrance(actions.threadId, item.messageId, item.headerKey) {
                TurnProcessToggleRow(
                    reasoningCount = item.reasoningCount,
                    toolCount = item.toolCount,
                    running = item.running,
                    expanded = item.expanded,
                    onToggle = { ChatStageFoldMemory.toggle(actions.foldScope, actions.threadId, item) },
                )
            }
            is ChatStageReasoningItem -> StageEntrance(actions.threadId, item.messageId, item.block.id) {
                ReasoningBlockRow(item.block)
            }
            is ChatStageToolGroupItem -> StageEntrance(actions.threadId, item.messageId, item.motionKey) {
                if (item.viewedImages) {
                    ViewedImages(actions.graph, actions.threadId, item.tools)
                } else {
                    ToolGroupRow(
                        groupId = item.groupId,
                        captures = item.captures,
                        tools = item.tools,
                        gate = item.gate,
                        projectName = actions.projectName,
                        onOpenFile = { path -> actions.openFile(path) },
                        onApprove = { gateId -> actions.approve(gateId) },
                        onDeny = { gateId -> actions.deny(gateId) },
                    )
                }
            }
            is ChatStageReportItem -> StageEntrance(actions.threadId, item.messageId, item.block.id) {
                SelectionContainer {
                    MarkdownText(
                        source = item.block.text,
                        fontSize = com.mio.state.Preference.TextSize.label.toInt(),
                        modifier = Modifier.fillMaxWidth(),
                        streaming = item.streaming,
                        onOpenLink = { link -> actions.openFile(link) },
                        imageLoader = { path -> actions.graph.workspace.readBytes(path) },
                    )
                }
            }
            is ChatStageCardItem -> StageEntrance(actions.threadId, item.messageId, item.block.id) {
                StageCardView(actions, item.block, item.messageId)
            }
            is ChatInterruptedItem -> InterruptedRow(actions = actions)
            is ChatDeliveryItem -> FileDeliverySection(
                graph = actions.graph,
                projectId = actions.projectId,
                message = item.message,
                onOpenFile = { path -> actions.openFile(path) },
                onRevealFile = { path -> actions.revealFile(path) },
            )
            is ChatFooterItem -> FooterRow(item = item, actions = actions)
        }
}

/** 顶部分页条：加载更早（可点）/ 正在加载 / 没有更多 / 失败可重试。 */
@Composable
private fun HistoryHeaderRow(ui: HistoryBarUi, onLoadOlder: () -> Unit) {
    val palette = LocalDeskPalette.current
    val clickableRow = ui is HistoryBarUi.LoadMore || (ui is HistoryBarUi.Error && ui.canRetry)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(if (clickableRow) Modifier.clickable(onClick = onLoadOlder) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        when (ui) {
            HistoryBarUi.LoadMore -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Rounded.ArrowUpward, contentDescription = null, tint = palette.accent, modifier = Modifier.size(14.dp))
                Text("加载更早的消息", color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
            }
            HistoryBarUi.Loading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                Text("正在加载更早的消息…", color = palette.textMuted, fontSize = DeskType.caption)
            }
            HistoryBarUi.NoMore -> Text("没有更多更早消息", color = palette.textMuted, fontSize = DeskType.caption)
            is HistoryBarUi.Error -> {
                Text(
                    text = if (ui.message.isBlank()) "加载更早历史失败" else "加载更早历史失败：${ui.message}",
                    color = palette.approval,
                    fontSize = DeskType.caption,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (ui.canRetry) {
                    Text("点击重试", color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 审批、提问、错误卡：沿用原有视觉与交互；与过程折叠无关，独立成 item 常显。 */
@Composable
private fun StageCardView(actions: ChatItemActions, block: MessageContentBlock, messageId: String) {
    when (block) {
        is ApprovalBlock -> SafetyGateCard(
            gate = block.gate,
            onApprove = { actions.approve(block.gate.id) },
            onDeny = { actions.deny(block.gate.id) },
        )
        is QuestionBlock -> QuestionGateCard(
            gate = block.gate,
            onAnswer = { selected, custom -> actions.answerQuestion(block.gate.eventId, selected, custom) },
            onReject = { actions.rejectQuestion(block.gate.eventId) },
        )
        is ErrorBlock -> ErrorBlockCard(block, actions, messageId)
        else -> Unit
    }
}

/**
 * 错误说明卡：保留友好标题、详情与可展开的原始错误，并按分类给出处理入口
 * （网络→快速重试，模型→打开模型设置，运行时→重启运行时/查看日志；顶部间距由 item.topGap 提供）。
 */
@Composable
private fun ErrorBlockCard(block: ErrorBlock, actions: ChatItemActions, messageId: String) {
    val palette = LocalDeskPalette.current
    val friendly = remember(block.message) { ErrorMessages.explain(block.message) }
    var rawErrorExpanded by remember(block.id) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.diffDelBg).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(friendly.title, color = palette.danger, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        if (friendly.detail.isNotBlank()) Text(friendly.detail, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            friendly.actions.forEach { action ->
                when (action) {
                    ErrorAction.QUICK_RETRY -> MessageTextAction("快速重试", accent = true) { actions.quickRetry(messageId) }
                    ErrorAction.OPEN_MODEL_SETTINGS -> MessageTextAction("打开模型设置", accent = true) { actions.openModelSettings() }
                    ErrorAction.RESTART_RUNTIME -> MessageTextAction("重启运行时", accent = true) { actions.restartRuntime() }
                    ErrorAction.OPEN_RUNTIME_LOGS -> MessageTextAction("查看日志", accent = true) { actions.openRuntimeLogs() }
                }
            }
            if (block.message.isNotBlank() && block.message != friendly.detail) {
                MessageTextAction(if (rawErrorExpanded) "收起原始错误" else "查看原始错误") { rawErrorExpanded = !rawErrorExpanded }
            }
        }
        if (rawErrorExpanded && block.message.isNotBlank() && block.message != friendly.detail) {
            SelectionContainer {
                Text(block.message, color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp, fontFamily = MonoFamily)
            }
        }
    }
}

/** 中断提示与“继续生成”：仅在最后一条消息被中断时生成。 */
@Composable
private fun InterruptedRow(actions: ChatItemActions) {
    val palette = LocalDeskPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("已中断", color = palette.textMuted, fontSize = DeskType.caption)
        MessageTextAction("继续生成", accent = true) { actions.continueGeneration() }
    }
}

/** 回复尾栏：只渲染左侧复制 / 分叉动作栏（元信息已移到模型选择器弹窗的“最近回复”）；出现在截图组之后。 */
@Composable
private fun FooterRow(item: ChatFooterItem, actions: ChatItemActions) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistantReplyActionBar(
            threadId = actions.threadId,
            messageId = item.messageId,
            copyText = item.copyText,
            branchState = item.branchState,
            onBranch = { actions.branch(item.messageId) },
        )
        val stats = buildList {
            if (com.mio.state.Preference.Duration.enabled && item.durationMs > 0) {
                add(formatTurnDuration(item.durationMs))
            }
            if (com.mio.state.Preference.Tokens.enabled) {
                item.inputTokens?.let { add("输入 $it tok") }
                item.outputTokens?.let { add("输出 $it tok") }
            }
        }
        if (stats.isNotEmpty()) {
            androidx.compose.material3.Text(stats.joinToString(" · "),
                fontSize = com.mio.theme.DeskType.caption,
                color = com.mio.theme.LocalDeskPalette.current.textMuted)
        }
    }
}

@Composable
private fun UserMessageItemView(item: ChatUserItem, actions: ChatItemActions) {
    // 只在新消息首次进入组合时认领入场；滑出回收或切换会话后回来不重播用户气泡入场。
    val isNew = remember(actions.threadId, item.messageId) {
        ChatAnimationMemory.isNew(actions.threadId, item.messageId)
    }
    UserMessageRow(
        graph = actions.graph,
        threadId = actions.threadId,
        message = item.message,
        isNew = isNew,
        onEdit = { actions.editFailedUserMessage(item.message.content) },
    )
}

/**
 * 用户消息气泡：右侧对齐。提交中 / 等待主机确认只在气泡左侧显示旋转加载圆，不再显示任何文字状态；
 * 左侧槽位始终预留，圆的出现与淡出不会改变气泡的宽度和位置，也就不会顶动聊天跟随。
 * 失败或结果未知保留错误说明与“重试 / 编辑后重发”；已发送保留复制 / 编辑 / 分叉操作栏。
 */
@Composable
private fun UserMessageRow(
    graph: AppGraph,
    threadId: String,
    message: ChatMessage,
    isNew: Boolean,
    onEdit: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val progress = remember(message.id) { Animatable(if (isNew) 0f else 1f) }
    LaunchedEffect(isNew, message.id) {
        if (isNew) progress.animateTo(1f, deskTween(ChatEntranceMillis))
    }
    val pending = userMessageShowsPending(message.sendState)
    Column(
        modifier = Modifier.fillMaxWidth().messageRise(progress),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SentGallery(graph, threadId, message.imageIds, false)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 固定宽度的左侧槽位：加载圆只在槽内淡入淡出，气泡右缘始终贴齐右边界，宽度也不因圆而变化。
            Box(Modifier.size(PendingIndicatorSlot), contentAlignment = Alignment.Center) {
                PendingSendIndicator(visible = pending)
            }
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
        when (message.sendState) {
            // 提交中 / 待主机确认：状态只由左侧旋转圆表达，气泡下方不再挂任何文字状态。
            SendState.SENDING, SendState.ACCEPTED -> Unit
            SendState.FAILED, SendState.UNKNOWN -> {
                val color = if (message.sendState == SendState.FAILED) palette.danger else palette.approval
                // 失败用分类后的可读标题与处理入口；结果未知保留原文，继续强调不会自动重发。
                val failedGuidance = remember(message.error) {
                    val error = message.error
                    if (message.sendState == SendState.FAILED && !error.isNullOrBlank()) ErrorMessages.explain(error) else null
                }
                val errorText = failedGuidance
                    ?.let { friendly -> listOf(friendly.title, friendly.detail).filter { it.isNotBlank() }.joinToString("\n") }
                    ?: message.error
                errorText?.takeIf { it.isNotBlank() }?.let { error ->
                    Text(
                        text = error, color = color, fontSize = DeskType.caption, lineHeight = 18.sp,
                        textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 560.dp),
                    )
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    failedGuidance?.actions?.filter { it != ErrorAction.QUICK_RETRY }?.forEach { action ->
                        when (action) {
                            ErrorAction.OPEN_MODEL_SETTINGS ->
                                MessageTextAction("打开模型设置", accent = true) { graph.shell.openSettings(SettingsSection.MODELS) }
                            ErrorAction.RESTART_RUNTIME ->
                                MessageTextAction("重启运行时", accent = true) { graph.restartIdleHost() }
                            ErrorAction.OPEN_RUNTIME_LOGS ->
                                MessageTextAction("查看日志", accent = true) { graph.shell.openRuntimeLogs() }
                            ErrorAction.QUICK_RETRY -> Unit
                        }
                    }
                    // 运行时问题用“重启运行时”代替普通重试；其他分类保留一键快速重试。
                    if (failedGuidance?.actions?.contains(ErrorAction.RESTART_RUNTIME) != true) {
                        MessageTextAction("快速重试", accent = true) { graph.agent.retrySend(threadId, message.id) }
                    }
                    MessageTextAction("编辑后重发", accent = true, onClick = onEdit)
                }
            }
            SendState.SENT -> MessageActionIconBar(
                copyText = message.content,
                copyDescription = "复制消息",
                onEdit = { graph.agent.startEdit(threadId, message.id, graph.shell::showToast) },
                onBranch = { graph.agent.branchFromMessage(threadId, message.id, graph.shell::showToast) },
            )
        }
    }
}

/** 提交中 / 等待主机确认的旋转加载圆：沿用主题强调色；只淡入淡出，不改变气泡布局。 */
@Composable
private fun PendingSendIndicator(visible: Boolean) {
    val palette = LocalDeskPalette.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(ChatStateFadeMillis, easing = ChatMotionEase)),
        exit = fadeOut(tween(ChatStateFadeMillis, easing = ChatMotionEase)),
    ) {
        CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(14.dp))
    }
}

@Composable
internal fun MessageTextAction(text: String, accent: Boolean = false, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = if (accent) palette.accent else palette.textMuted,
        fontSize = DeskType.caption,
        fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 4.dp),
    )
}

private fun AppGraph.restartIdleHost() {
    if (agent.runningThreads.value.isEmpty()) engine.restart()
    else shell.showToast("仍有任务运行，结束后可重启")
}
