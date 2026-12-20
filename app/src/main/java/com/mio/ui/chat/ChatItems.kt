package com.mio.ui.chat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mio.core.model.ApprovalBlock
import com.mio.core.model.ChatMessage
import com.mio.core.model.ErrorBlock
import com.mio.core.model.MessageContentBlock
import com.mio.core.model.MessageRole
import com.mio.core.model.Project
import com.mio.core.model.ReasoningBlock
import com.mio.core.model.SafetyGateState
import com.mio.core.model.TextBlock
import com.mio.core.model.ToolCallState
import com.mio.data.browser.BrowserCapture
import com.mio.data.browser.owner
import com.mio.state.ThreadHistoryState

/*
 * 对话列表的纯逻辑 item 模型与构建器：
 * 把一条助手消息从“一个巨型 item”拆成阶段头、过程块、汇报正文、独立卡片、交付、截图、尾栏等细粒度 item。
 * 收起阶段的过程块在这里直接不生成 item（也就不会被 LazyColumn 组合）；列表滚动/定位只通过稳定 key 映射下标。
 */

/** item 稳定 key 约定：历史分页条不带消息前缀；所有消息相关 item 以 "m:" 开头，便于识别消息 item。 */
internal object ChatItemKeys {
    const val HistoryHeader: String = "history:header"
    const val MessagePrefix: String = "m:"

    fun user(messageId: String): String = "$MessagePrefix$messageId"
    fun gallery(messageId: String): String = "$MessagePrefix$messageId:gallery"
    fun interrupted(messageId: String): String = "$MessagePrefix$messageId:interrupted"
    fun delivery(messageId: String): String = "$MessagePrefix$messageId:delivery"
    fun footer(messageId: String): String = "$MessagePrefix$messageId:footer"

    /** 阶段头与阶段内单元共用 "m:<messageId>#<稳定 key>"：阶段头 key 以 "#header" 结尾，不会与块 key 冲突。 */
    fun stage(messageId: String, stableKey: String): String = "$MessagePrefix$messageId#$stableKey"

    fun isMessageItemKey(key: Any?): Boolean = key is String && key.startsWith(MessagePrefix)
}

/** 列表纵向间距：与 task-12 消息内 Column 的间距一致，改由各 item 的 topGap 表达（LazyColumn 不再统一 spacedBy）。 */
internal object ChatItemSpacing {
    val Message = 20.dp
    val Stage = 8.dp
    val AfterStageHeaderExpanded = 6.dp
    val AfterStageHeaderCollapsed = 8.dp
    val AfterReasoning = 4.dp
    val CardLeading = 4.dp
    val ErrorCardLeading = 8.dp
    val Footer = 6.dp
    /** SentGallery 内部 LazyRow 自带 8dp 底部内边距，紧随其后的 item 不再重复加间距。 */
    val AfterGallery = 0.dp
}

/** 列表顶部的历史分页条状态。 */
@Immutable
internal sealed interface HistoryBarUi {
    /** 主机还有更早历史，可点击（或滚到顶）加载。 */
    @Immutable
    data object LoadMore : HistoryBarUi

    /** 正在向主机读取更早一页。 */
    @Immutable
    data object Loading : HistoryBarUi

    /** 已经加载到头，没有更早消息。 */
    @Immutable
    data object NoMore : HistoryBarUi

    /** 最近一次加载失败；canRetry 为 true 时可点击重试。 */
    @Immutable
    data class Error(val message: String, val canRetry: Boolean) : HistoryBarUi
}

/**
 * 根据主机的分页状态得到顶部条 UI：
 * - 没有条目（旧/离线/未连接线程）→ 不显示分页条，照常渲染本地全部；
 * - 正在加载 > 失败 > 还有更多；
 * - 已经到顶（没有更多）时不显示顶部条，避免短会话或无历史线程顶部长期挂一行“没有更多更早消息”。
 */
internal fun historyBarUi(state: ThreadHistoryState?): HistoryBarUi? = when {
    state == null -> null
    state.loading -> HistoryBarUi.Loading
    state.error != null -> HistoryBarUi.Error(message = state.error, canRetry = state.hasMore)
    state.hasMore -> HistoryBarUi.LoadMore
    else -> null
}

/** 一个 LazyColumn item 的不可变描述；equals 相等即视为同一份内容，可跳过重组。 */
@Immutable
internal sealed interface ChatItem {
    val key: String
    val contentType: String
    val topGap: Dp
    val foldMotion: Boolean? get() = null
    val foldProgress: FoldProgress? get() = null

    /** 所属消息 id；历史分页条没有所属消息。 */
    val messageId: String?

    /**
     * 是否自带入场动效（StageEntrance 或用户气泡自身的淡入）：自带时 LazyColumn 的 animateItem 不再重复淡入，
     * 只保留位置移动与退出淡出。
     */
    val builtInEntrance: Boolean get() = false
}

/** 顶部分页条：加载更早 / 正在加载 / 没有更多 / 失败重试。 */
@Immutable
internal data class ChatHistoryHeaderItem(
    val ui: HistoryBarUi,
    override val topGap: Dp = 0.dp,
) : ChatItem {
    override val key: String get() = ChatItemKeys.HistoryHeader
    override val contentType: String get() = "history-header"
    override val messageId: String? get() = null
}

/** 用户消息：整条气泡（含图片、左侧加载圆、错误与重试、已发送操作栏）保持一个 item，不拆分。 */
@Immutable
internal data class ChatUserItem(
    override val messageId: String,
    val message: ChatMessage,
    override val topGap: Dp = ChatItemSpacing.Message,
) : ChatItem {
    override val key: String get() = ChatItemKeys.user(messageId)
    override val contentType: String get() = "user-message"
    override val builtInEntrance: Boolean get() = true
}

/** 助手消息开头“已查看 N 张图片”看图组（上一条用户消息带图且本轮已有内容时显示）。 */
@Immutable
internal data class ChatAssistantGalleryItem(
    override val messageId: String,
    val imageIds: List<String>,
    override val topGap: Dp = ChatItemSpacing.Message,
) : ChatItem {
    override val key: String get() = ChatItemKeys.gallery(messageId)
    override val contentType: String get() = "assistant-gallery"
    override val builtInEntrance: Boolean get() = true
}

/** 单个阶段自己的折叠头（“思考与 x 次工具调用”），计数只属于本阶段。 */
@Immutable
internal data class ChatStageHeaderItem(
    override val messageId: String,
    val stageId: String,
    val headerKey: String,
    val reasoningCount: Int,
    val toolCount: Int,
    val running: Boolean,
    val expanded: Boolean,
    override val topGap: Dp,
) : ChatItem {
    override val key: String get() = ChatItemKeys.stage(messageId, headerKey)
    override val contentType: String get() = "stage-header"
    override val builtInEntrance: Boolean get() = true
}

/** 阶段内一段思考行；仅阶段展开时生成。 */
@Immutable
internal data class ChatStageReasoningItem(
    override val messageId: String,
    val block: ReasoningBlock,
    override val topGap: Dp,
    override val foldMotion: Boolean? = null,
    override val foldProgress: FoldProgress? = null,
) : ChatItem {
    override val key: String get() = ChatItemKeys.stage(messageId, block.id)
    override val contentType: String get() = "stage-reasoning"
    override val builtInEntrance: Boolean get() = true
}

/** 阶段内连续工具调用组（或“已查看图片”组）；仅阶段展开时生成。 */
@Immutable
internal data class ChatStageToolGroupItem(
    override val messageId: String,
    val groupId: String,
    val tools: List<ToolCallState>,
    val viewedImages: Boolean,
    val gate: SafetyGateState?,
    override val topGap: Dp,
    override val foldMotion: Boolean? = null,
    override val foldProgress: FoldProgress? = null,
    val captures: Map<String, List<BrowserCapture>> = emptyMap(),
) : ChatItem {
    // 组入场只播一次，新工具在组内自行展开。
    val motionKey: String get() = groupId
    override val key: String get() = ChatItemKeys.stage(messageId, groupId)
    override val contentType: String get() = if (viewedImages) "stage-viewed-images" else "stage-tool-group"
    override val builtInEntrance: Boolean get() = true
}

/** 阶段汇报正文：始终生成 item，不随过程折叠。 */
@Immutable
internal data class ChatStageReportItem(
    override val messageId: String,
    val block: TextBlock,
    val streaming: Boolean,
    override val topGap: Dp,
) : ChatItem {
    override val key: String get() = ChatItemKeys.stage(messageId, block.id)
    override val contentType: String get() = "stage-report"
    override val builtInEntrance: Boolean get() = true
}

/** 审批 / 提问 / 错误卡：独立显示，不随过程折叠。 */
@Immutable
internal data class ChatStageCardItem(
    override val messageId: String,
    val block: MessageContentBlock,
    override val topGap: Dp,
) : ChatItem {
    override val key: String get() = ChatItemKeys.stage(messageId, block.id)
    override val contentType: String get() = "stage-card"
    override val builtInEntrance: Boolean get() = true
}

/** 中断提示与“继续生成”。 */
@Immutable
internal data class ChatInterruptedItem(
    override val messageId: String,
    override val topGap: Dp,
) : ChatItem {
    override val key: String get() = ChatItemKeys.interrupted(messageId)
    override val contentType: String get() = "interrupted"
}

/** 交付文件区：仅在非流式且确有候选路径时生成 item。 */
@Immutable
internal data class ChatDeliveryItem(
    override val messageId: String,
    val message: ChatMessage,
    override val topGap: Dp,
) : ChatItem {
    override val key: String get() = ChatItemKeys.delivery(messageId)
    override val contentType: String get() = "delivery"
}

/** 回复尾栏分叉按钮的状态：只有整轮结束且消息带后端原生锚点时才真正可用。 */
internal enum class ReplyBranchState {
    /** 可原生分叉。 */
    READY,

    /** 本轮尚未结束（含工具间隙），结束后自动启用。 */
    WAITING_FOR_TURN_END,

    /** 这条回复缺少后端锚点，无法原生分叉。 */
    UNAVAILABLE,
}

/**
 * 回复尾栏：只保留左侧复制 / 分叉操作（模型与 Token 已移到模型选择器弹窗的“最近回复”）。
 * 真实助手回复一旦有可复制正文或原生分叉锚点就生成并保持，正文流式输出与工具间隙期间都不消失；
 * 主机通知、本地错误条、提问占位等伪助手消息不生成回复动作栏。
 */
@Immutable
internal data class ChatFooterItem(
    override val messageId: String,
    /** 当前已输出的可复制正文快照（流式期间随正文增长）。 */
    val copyText: String,
    /** 分叉按钮当前状态：就绪 / 等本轮结束 / 缺少锚点。 */
    val branchState: ReplyBranchState,
    override val topGap: Dp,
    val durationMs: Long = 0L,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
) : ChatItem {
    override val key: String get() = ChatItemKeys.footer(messageId)
    override val contentType: String get() = "footer"
}

/** 运行中 / 本轮仍在流式输出且为最后一阶段的阶段引用：列表据此在阶段之外登记“运行中曾自动展开”。 */
@Immutable
internal data class LiveStageRef(val messageId: String, val stageId: String)

/** 列表构建结果：items 为最终 LazyColumn 数据源，liveStages 为需要登记 everLive 的阶段。 */
internal data class ChatListBuildResult(
    val items: List<ChatItem>,
    val liveStages: List<LiveStageRef>,
)

/**
 * 构建对话列表的 LazyColumn item 序列（纯函数，便于单测）。
 *
 * @param messages 当前应渲染的消息（调用方已按主机窗口过滤，见 visibleMessagesForWindow）。
 * @param lastThreadMessageId 本地线程最后一条消息 id（判断“已中断”提示是否挂在当前末尾消息上）。
 * @param project 当前工作区，用于判断是否存在交付文件候选。
 * @param captures 当前会话的浏览器截图（已按 threadId 过滤去重），按工具调用 ID 关联。
 * @param historyBar 顶部分页条状态；null 表示不显示（旧/离线线程）。
 * @param threadRunning 整轮是否仍在运行（含工具间隙）；仅缺少锚点的回复等待回合结束。
 * @param overrideOf 用户手动展开/收起（按消息 id + 稳定阶段 id 查询）。
 * @param everLiveOf 该阶段是否运行中曾自动展开过（按消息 id + 稳定阶段 id 查询）。
 * @param deliveryLookup 可选的交付候选判定（列表侧按消息实例缓存的 O(1) 查询，避免每个流式增量都对全部历史消息重跑路径正则）；
 *   为 null 时按 [project] 现算。
 */
internal fun buildChatListItems(
    messages: List<ChatMessage>,
    lastThreadMessageId: String? = messages.lastOrNull()?.id,
    project: Project? = null,
    captures: List<BrowserCapture> = emptyList(),
    historyBar: HistoryBarUi? = null,
    threadRunning: Boolean = false,
    overrideOf: (messageId: String, stageId: String) -> Boolean? = { _, _ -> null },
    everLiveOf: (messageId: String, stageId: String) -> Boolean = { _, _ -> false },
    motionOf: (String, String) -> Boolean? = { _, _ -> null },
    progressOf: (String, String) -> FoldProgress? = { _, _ -> null },
    deliveryLookup: ((ChatMessage) -> Boolean)? = null,
    combine: Boolean = true,
    reasoningMode: Int = 0,
    toolMode: Int = 0,
): ChatListBuildResult {
    val items = ArrayList<ChatItem>()
    val liveStages = ArrayList<LiveStageRef>()
    if (historyBar != null) items += ChatHistoryHeaderItem(ui = historyBar)
    val candidates = if (captures.any { it.toolId == null }) messages.flatMap { it.toolCalls } else emptyList()
    val byTool = captures.groupBy { it.owner(candidates) }

    messages.forEachIndexed { index, message ->
        if (message.role == MessageRole.USER) {
            items += ChatUserItem(messageId = message.id, message = message, topGap = ChatItemSpacing.Message)
            return@forEachIndexed
        }
        val messageId = message.id
        // 助手消息内各 item 的 topGap 游标：初值为与上一条消息的间距，每生成一个 item 后更新为它后面的间距。
        var gap = ChatItemSpacing.Message
        var emitted = false
        val previous = messages.getOrNull(index - 1)
        if (previous?.role == MessageRole.USER && previous.imageIds.isNotEmpty() &&
            (message.content.isNotEmpty() || message.thinking.isNotEmpty() || message.toolCalls.isNotEmpty())
        ) {
            items += ChatAssistantGalleryItem(messageId = messageId, imageIds = previous.imageIds, topGap = gap)
            emitted = true
            gap = ChatItemSpacing.AfterGallery
        }
        val baseBlocks = chatMessageBlocks(message)
        val stages = buildChatStages(baseBlocks, combine)
        val inlineGate = if (baseBlocks.none { it is ApprovalBlock }) message.safetyGate else null
        stages.forEachIndexed { stageIndex, stage ->
            val isLastStage = stageIndex == stages.lastIndex
            val liveNow = stage.isLive || (message.streaming && isLastStage)
            if (liveNow && stage.hasProcess) liveStages += LiveStageRef(messageId, stage.id)
            val expanded = resolveStageExpanded(
                override = overrideOf(messageId, stage.id) ?: when {
                    stage.hasToolAttention -> null
                    stage.reasoningCount > 0 && reasoningMode == 1 || stage.toolCount > 0 && toolMode == 1 -> true
                    (stage.reasoningCount == 0 || reasoningMode == 2) && (stage.toolCount == 0 || toolMode == 2) -> false
                    else -> null
                },
                everLive = everLiveOf(messageId, stage.id) || liveNow,
                stage = stage,
                interrupted = message.interrupted,
            )
            val motion = motionOf(messageId, stage.id)
            if (stage.hasProcess) {
                if (stageIndex > 0) gap = ChatItemSpacing.Stage
                items += ChatStageHeaderItem(
                    messageId = messageId,
                    stageId = stage.id,
                    headerKey = stage.headerKey,
                    reasoningCount = stage.reasoningCount,
                    toolCount = stage.toolCount,
                    running = stage.isLive,
                    expanded = expanded,
                    topGap = gap,
                )
                emitted = true
                gap = if (expanded || motion == false) ChatItemSpacing.AfterStageHeaderExpanded else ChatItemSpacing.AfterStageHeaderCollapsed
            }
            val progress = progressOf(messageId, stage.id)
            stage.units.forEachIndexed { unitIndex, unit ->
                when (unit) {
                    is ChatStageUnit.Reasoning -> if (expanded || motion == false) {
                        items += ChatStageReasoningItem(messageId = messageId, block = unit.block, topGap = gap, foldMotion = motion, foldProgress = progress)
                        emitted = true
                        gap = ChatItemSpacing.AfterReasoning
                    }
                    is ChatStageUnit.ToolGroup -> if (expanded || motion == false) {
                        items += ChatStageToolGroupItem(
                            messageId = messageId,
                            groupId = unit.groupId,
                            foldMotion = motion, foldProgress = progress,
                            tools = unit.tools,
                            captures = unit.tools.mapNotNull { t -> byTool[t.id]?.let { t.id to it } }.toMap(),
                            viewedImages = unit.viewedImages,
                            gate = inlineGate?.takeIf { gate -> unit.tools.any { it.id == gate.toolCallId } || gate.toolCallId.isBlank() },
                            topGap = gap,
                        )
                        emitted = true
                        gap = 0.dp
                    }
                    is ChatStageUnit.Report -> {
                        // 汇报正文始终生成 item；空白正文不产生可见内容（正常块构建已过滤）。
                        if (unit.block.text.isNotBlank()) {
                            val streaming = message.streaming && isLastStage && unitIndex == stage.units.lastIndex
                            items += ChatStageReportItem(messageId = messageId, block = unit.block, streaming = streaming, topGap = gap)
                            emitted = true
                            gap = 0.dp
                        }
                    }
                    is ChatStageUnit.Card -> {
                        val leading = if (unit.block is ErrorBlock) ChatItemSpacing.ErrorCardLeading else ChatItemSpacing.CardLeading
                        items += ChatStageCardItem(messageId = messageId, block = unit.block, topGap = gap + leading)
                        emitted = true
                        gap = 0.dp
                    }
                }
            }
        }
        if (message.interrupted && messageId == lastThreadMessageId) {
            items += ChatInterruptedItem(messageId = messageId, topGap = gap)
            emitted = true
            gap = 0.dp
        }
        val hasDelivery = !message.streaming &&
            (deliveryLookup?.invoke(message) ?: DeliveryFiles.candidates(message, project).isNotEmpty())
        if (hasDelivery) {
            items += ChatDeliveryItem(messageId = messageId, message = message, topGap = gap)
            emitted = true
            gap = 0.dp
        }
        // 尾栏：真实助手回复一旦有可复制正文或原生分叉锚点就生成并保持，不再以整条消息非流式为前提。
        // 主机通知、本地错误条、提问占位等伪助手消息没有可执行动作，不生成尾栏；空白占位仍不产生任何 item。
        val copyText = replyCopyText(message, baseBlocks)
        val branchable = !message.nativeAnchor.isNullOrBlank() || (!threadRunning && !message.streaming && copyText.isNotBlank())
        if (isAssistantReplyMessage(message) && (copyText.isNotBlank() || branchable)) {
            val branchState = when {
                !branchable && (threadRunning || message.streaming) -> ReplyBranchState.WAITING_FOR_TURN_END
                !branchable -> ReplyBranchState.UNAVAILABLE
                else -> ReplyBranchState.READY
            }
            items += ChatFooterItem(
                messageId = messageId,
                copyText = copyText,
                branchState = branchState,
                topGap = gap + ChatItemSpacing.Footer,
                durationMs = message.durationMs,
                inputTokens = message.inputTokens,
                outputTokens = message.outputTokens,
            )
        }
    }
    return ChatListBuildResult(items = items, liveStages = liveStages)
}

/** 回复的复制文本：优先拼接各正文 TextBlock，空时回退旧字段 content。 */
internal fun replyCopyText(message: ChatMessage, baseBlocks: List<MessageContentBlock> = chatMessageBlocks(message)): String =
    baseBlocks.filterIsInstance<TextBlock>().map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n")
        .ifBlank { message.content }

/** 消息 id → 该消息首个 item 在列表中的下标；搜索定位 target 与部分恢复逻辑必须用这张映射，不能拿消息下标当 item 下标。 */
internal fun chatMessageFirstItemIndices(items: List<ChatItem>): Map<String, Int> {
    val out = HashMap<String, Int>()
    items.forEachIndexed { index, item ->
        item.messageId?.let { id -> out.putIfAbsent(id, index) }
    }
    return out
}

/**
 * 会话切回时把保存的滚动位置（首可见 item 的稳定 key + 旧下标）解析为当前 item 列表里的下标：
 * key 仍存在则跟随它（item 增删/折叠后也能定位到同一条内容），否则回退旧下标并夹在有效范围内。
 */
internal fun resolveScrollRestoreIndex(savedKey: String?, savedIndex: Int, items: List<ChatItem>): Int {
    if (items.isEmpty()) return 0
    if (savedKey != null) {
        val found = items.indexOfFirst { it.key == savedKey }
        if (found >= 0) return found
    }
    return savedIndex.coerceIn(0, items.lastIndex)
}

/** 滚动锚点：首个可见消息 item 的稳定 key 与相对内容区顶部的像素位移（正值表示在视口顶部下方）。 */
internal data class ChatScrollAnchor(val key: String, val topOffsetPx: Int)

/** 某会话的浏览器截图：按 threadId 过滤并按截图 id 去重，保持 store 的先后顺序（旧→新）。 */
internal fun browserCapturesForThread(captures: List<BrowserCapture>?, threadId: String): List<BrowserCapture> =
    captures.orEmpty().filter { it.threadId == threadId }.distinctBy { it.id }
