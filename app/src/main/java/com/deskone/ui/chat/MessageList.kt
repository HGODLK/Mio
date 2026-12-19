package com.deskone.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.ApprovalBlock
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ErrorBlock
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionBlock
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.motion.deskTween
import com.deskone.state.visibleMessagesForWindow
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val BOTTOM_SCROLL_OFFSET = 100_000

/** 一次加载更早历史的滚动锚点请求：记录发起时的首可见消息锚点与列表形态，加载成功后据此恢复不跳。 */
private data class PendingAnchorRequest(
    val anchor: ChatScrollAnchor?,
    val itemCount: Int,
    val firstKey: String?,
    val lastKey: String?,
)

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
    val threadId = thread.id

    // 主机已加载窗口：有条目时只渲染窗口内消息 + 本地未确认/失败/未知乐观用户消息 + 本地 agent-error；
    // 没有条目（旧/离线/未连接线程）照常显示本地全部。
    val windowIdsByThread by graph.agent.windowMessageIds.collectAsState()
    val windowIds = windowIdsByThread[threadId]
    val messages = remember(thread.messages, windowIds) { visibleMessagesForWindow(thread.messages, windowIds) }
    val historyStates by graph.agent.historyStates.collectAsState()
    val historyState = historyStates[threadId]
    val historyBar = historyBarUi(historyState)
    // 浏览器截图：进程内 store 按 threadId 存；再按 capture.threadId 过滤并按 id 去重，挂到当前（最后一个）助手消息末尾。
    val capturesByThread by graph.browserCaptures.captures.collectAsState()
    val captures = remember(capturesByThread, threadId) { browserCapturesForThread(capturesByThread[threadId], threadId) }
    val project = graph.threads.project(thread.projectId)
    // 交付候选判定按消息实例缓存：流式期间已完成的历史消息实例不变，直接命中缓存 O(1) 返回；
    // 只有新完成 / 新出现的助手消息才跑一次路径扫描，避免每个流式增量都对窗口内全部历史正文重跑正则。
    val deliveryCache = remember(project?.id, threadId) { java.util.IdentityHashMap<ChatMessage, Boolean>() }
    val deliveryLookup: (ChatMessage) -> Boolean = { message ->
        deliveryCache.getOrPut(message) { DeliveryFiles.candidates(message, project).isNotEmpty() }
    }

    // 逐阶段折叠记忆：订阅 revision，手动展开/收起或登记“运行中曾展开”后重建 item 列表。
    // 状态本身是普通并发 Map（不依赖 Compose 运行时，便于纯 JVM 单测），按 线程 + 消息 + 稳定阶段 id 隔离。
    val foldRevision by ChatStageFoldMemory.revision.collectAsState()
    val lastThreadMessageId = thread.messages.lastOrNull()?.id
    val built = remember(threadId, messages, lastThreadMessageId, project, captures, historyBar, foldRevision) {
        buildChatListItems(
            messages = messages,
            lastThreadMessageId = lastThreadMessageId,
            project = project,
            captures = captures,
            historyBar = historyBar,
            overrideOf = { messageId, stageId -> ChatStageFoldMemory.override(threadId, messageId, stageId) },
            everLiveOf = { messageId, stageId -> ChatStageFoldMemory.everLive(threadId, messageId, stageId) },
            deliveryLookup = deliveryLookup,
        )
    }
    val listItems = built.items
    // 消息 id → 首个 item 下标：target 定位、首屏命中都必须走这张映射，不能拿消息下标当 item 下标。
    val firstIndexByMessage = remember(listItems) { chatMessageFirstItemIndices(listItems) }
    // 运行中自动展开过的阶段登记到记忆：完成瞬间、item 被回收、切换会话回来都保持展开，不闪不跳。
    SideEffect {
        built.liveStages.forEach { ref -> ChatStageFoldMemory.markLive(threadId, ref.messageId, ref.stageId) }
    }

    // 入场记忆：线程首次组合时把本地已有消息与助手单元登记为“已见”，切回旧会话 / 展开旧折叠不重播历史入场；
    // 之后新出现的消息、流式追加的新阶段 / 新块仍会正常入场一次。
    val animationMemoryReady = remember(threadId) {
        ChatAnimationMemory.prime(threadId, thread.messages.map { it.id })
        thread.messages.forEach { message ->
            if (message.role == MessageRole.ASSISTANT) {
                ChatAnimationMemory.primeUnits(threadId, message.id, assistantPrimingKeys(message))
            }
        }
        true
    }
    if (!animationMemoryReady) return

    val shell by graph.shell.state.collectAsState()
    val target = shell.messageTarget?.takeIf { it.threadId == threadId }
    val saved = remember(threadId) { ChatScrollMemory.get(threadId) }
    val initialHit = remember(threadId) { target?.let { hit -> firstIndexByMessage[hit.messageId] } }
    val listState = remember(threadId) {
        if (initialHit != null) LazyListState(initialHit, 0)
        else LazyListState(
            resolveScrollRestoreIndex(saved?.key, saved?.index ?: 0, listItems),
            (saved?.offset ?: 0).coerceAtLeast(0),
        )
    }
    val scope = rememberCoroutineScope()
    var follow by remember(threadId) { mutableStateOf(initialHit == null && (saved?.follow ?: true)) }
    val latestItems by rememberUpdatedState(listItems)
    val autoScrolling = remember(threadId) { mutableStateOf(false) }
    val followJob = remember(threadId) { arrayOfNulls<Job>(1) }
    // 一次“加载更早”的锚点请求：记录发起时的首可见消息锚点与列表形态，加载成功后据此恢复不跳。
    var pendingAnchor by remember(threadId) { mutableStateOf<PendingAnchorRequest?>(null) }
    // 首次进入线程时先不武装自动加载：等初始定位（默认追底/恢复位置）落定后，只有离开顶部再回到顶部才自动翻页，
    // 避免打开会话的瞬间就被顶部触发加载。
    val autoLoadArmed = remember(threadId) { mutableStateOf(false) }
    fun cancelScroll() {
        followJob[0]?.cancel()
        followJob[0] = null
    }
    fun scrollToBottom(animated: Boolean) {
        val lastIndex = latestItems.lastIndex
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
    DisposableEffect(threadId, listState) {
        onDispose {
            cancelScroll()
            // item 下标会随阶段展开/折叠变化：同时保存首可见 item 的稳定 key，切回时按 key 重新定位。
            val firstVisibleKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
            ChatScrollMemory.save(threadId, firstVisibleKey, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, follow)
        }
    }
    // 只由这一处滚动状态处理用户意图：上滑即停止跟随，程序动画不回写用户选择。
    LaunchedEffect(listState, threadId) {
        var manualScroll = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !autoScrolling.value) {
                manualScroll = true
                follow = false
                // 用户在加载期间主动滚动：放弃本次锚点恢复，把滚动控制权交给用户，避免加载完成时把人拽回去。
                pendingAnchor = null
            } else if (!scrolling && manualScroll) {
                manualScroll = false
                follow = !listState.canScrollForward
            }
        }
    }

    // ── 加载更早历史：顶部条状态、滚到顶自动加载、prepend 后恢复锚点 ──────────────────────────────
    fun captureAnchor(): ChatScrollAnchor? {
        val info = listState.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull { ChatItemKeys.isMessageItemKey(it.key) } ?: return null
        return ChatScrollAnchor(key = first.key as String, topOffsetPx = first.offset - info.beforeContentPadding)
    }
    fun requestOlderHistory() {
        val state = historyState ?: return
        if (state.loading || !state.hasMore) return
        autoLoadArmed.value = false
        // 主动查看更早内容：停止追底，避免 prepend 后被“跟随底部”拉走锚点；用户可随时点“回到底部”恢复跟随。
        follow = false
        // 用 rememberUpdatedState 的最新列表形态登记，自动加载回调跨重组持有时也不会记录过期快照。
        val currentItems = latestItems
        pendingAnchor = PendingAnchorRequest(
            anchor = captureAnchor(),
            itemCount = currentItems.size,
            firstKey = currentItems.firstOrNull()?.key,
            lastKey = currentItems.lastOrNull()?.key,
        )
        if (!graph.agent.loadOlderHistory(threadId)) pendingAnchor = null
    }
    val latestRequestOlder by rememberUpdatedState<() -> Unit> { requestOlderHistory() }
    // 稳定的回调实例传给 item，避免每次重组生成新 lambda 导致所有 item 失去跳过重组的机会。
    val stableLoadOlder: () -> Unit = remember(threadId) { { latestRequestOlder() } }

    LaunchedEffect(listState, threadId, historyState?.hasMore, historyState?.loading, historyState?.error, target?.messageId) {
        val state = historyState
        if (state == null || !state.hasMore || state.loading || state.error != null) return@LaunchedEffect
        snapshotFlow {
            listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0 &&
                listState.layoutInfo.totalItemsCount > 0
        }.distinctUntilChanged().collect { atTop ->
            if (!atTop) {
                autoLoadArmed.value = true
            } else if (autoLoadArmed.value && target == null) {
                requestOlderHistory()
            }
        }
    }

    LaunchedEffect(listItems, historyState?.loading, threadId) {
        val pending = pendingAnchor ?: return@LaunchedEffect
        if (historyState?.loading == true) return@LaunchedEffect
        val changed = listItems.size != pending.itemCount ||
            listItems.firstOrNull()?.key != pending.firstKey ||
            listItems.lastOrNull()?.key != pending.lastKey
        if (!changed) {
            // 加载失败或没有新页：丢弃本次锚点，等用户重试或下次触发。
            if (historyState?.error != null || historyState?.hasMore == false) pendingAnchor = null
            return@LaunchedEffect
        }
        pendingAnchor = null
        val anchor = pending.anchor ?: return@LaunchedEffect
        val index = listItems.indexOfFirst { it.key == anchor.key }
        if (index < 0) return@LaunchedEffect
        autoScrolling.value = true
        try {
            // 先把锚点消息放到内容区顶部，再按它相对内容区顶部的旧位移滚回去：
            // 新加载的更早 item 填在它上方，用户正在看的那条消息在屏幕上的位置保持不变。
            listState.scrollToItem(index, 0)
            if (anchor.topOffsetPx != 0) {
                listState.scroll { scrollBy(-anchor.topOffsetPx.toFloat()) }
            }
        } finally {
            autoScrolling.value = false
        }
    }

    // ── 跟随底部 ────────────────────────────────────────────────────────────────
    val last = messages.lastOrNull()
    val contentSignal = listOf(
        last?.id, last?.content?.length, last?.thinking?.length, last?.blocks?.size,
        last?.blocks?.lastOrNull()?.let(::blockFingerprint), last?.toolCalls?.lastOrNull()?.result?.length,
        last?.sendState, last?.streaming,
        // 尾栏 / 交付 / 截图等 item 的增删也要触发追底（例如流式结束尾栏淡入、新截图到达）。
        listItems.size, listItems.lastOrNull()?.key,
    ).joinToString("|")
    LaunchedEffect(contentSignal, messages.size, threadId) {
        // 从搜索结果继续发言时恢复跟随，异步排版暂时填不满屏幕时则保留定位。
        if (last?.sendState == SendState.SENDING && target == null) follow = true
        if (follow && listItems.isNotEmpty()) {
            withFrameNanos { }
            if (follow) scrollToBottom(animated = false)
        }
    }
    // 异步排版和分栏缩放会改变尾条高度（含阶段展开、首入动效、完成后的操作栏），用户上翻时停止追底。
    LaunchedEffect(listState, threadId) {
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

    // ── 搜索 / 跳转定位：message id → item 下标；目标在更早窗口时逐页加载直到进入窗口 ─────────────
    val targetIndex = target?.let { firstIndexByMessage[it.messageId] }
    val targetExistsLocally = target != null && thread.messages.any { it.id == target.messageId }
    LaunchedEffect(
        target?.messageId, threadId, targetIndex, targetExistsLocally,
        historyState?.hasMore, historyState?.loading, historyState?.error,
    ) {
        val hit = target ?: return@LaunchedEffect
        val index = targetIndex
        if (index != null) {
            follow = false
            cancelScroll()
            listState.scrollToItem(index)
            graph.shell.clearTarget(hit)
            return@LaunchedEffect
        }
        if (!targetExistsLocally) {
            // 本地也没有这条消息（已删除等）：清掉目标，避免一直挂着。
            graph.shell.clearTarget(hit)
            return@LaunchedEffect
        }
        val state = historyState
        if (state == null) {
            // 没有分页状态却不在可见列表：无法再加载，清掉目标避免卡住。
            graph.shell.clearTarget(hit)
            return@LaunchedEffect
        }
        // 目标消息在更早历史里：停止追底，按游标一页页加载，直到它进入窗口后直接跳转；失败时保留目标等手动重试。
        follow = false
        if (state.hasMore && !state.loading && state.error == null) {
            pendingAnchor = null
            graph.agent.loadOlderHistory(threadId)
        } else if (!state.hasMore && !state.loading) {
            graph.shell.clearTarget(hit)
        }
    }

    val showJumpButton by remember(threadId) { derivedStateOf { !follow && listState.canScrollForward } }
    val actions = rememberChatItemActions(
        graph = graph,
        threadId = threadId,
        projectId = thread.projectId,
        projectName = projectName,
        onOpenFile = onOpenFile,
        onRevealFile = onRevealFile,
        onEditUser = onEditUser,
    )
    // 动画规格只在进入列表时创建一次：重组时复用同一实例，不扰动正在进行的让位 / 淡出动画。
    val itemFadeIn = remember { tween<Float>(ChatEntranceMillis, easing = ChatMotionEase) }
    val itemPlacement = remember { tween<IntOffset>(ChatRevealEnterMillis, easing = ChatMotionEase) }
    val itemFadeOut = remember { tween<Float>(ChatRevealExitMillis, easing = ChatMotionEase) }

    com.deskone.ui.components.WindowScene(Modifier.fillMaxSize(), body = {
        LazyColumn(
            state = listState,
            modifier = Modifier.align(Alignment.Center).widthIn(max = 960.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = topPadding, bottom = bottomPadding),
            // 消息内各 item 的间距改由 item.topGap 表达（收起阶段不生成过程 item，间距仍连续），不再统一 spacedBy。
        ) {
            itemsIndexed(
                items = listItems,
                key = { _, item -> item.key },
                contentType = { _, item -> item.contentType },
            ) { index, item ->
                val itemModifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (index == 0) 0.dp else item.topGap)
                    .animateItem(
                        // 自带首入动效（StageEntrance / 用户气泡自身淡入）的 item 不重复淡入；其余（分页条、尾栏、截图、交付等）由 animateItem 淡入。
                        fadeInSpec = if (item.builtInEntrance) null else itemFadeIn,
                        // 插入/删除（收起阶段、加载更早、尾栏出现）时其余 item 平滑让位；被移除的过程项约 180ms 淡出。
                        placementSpec = itemPlacement,
                        fadeOutSpec = itemFadeOut,
                    )
                ChatItemView(
                    item = item,
                    actions = actions,
                    onLoadOlder = stableLoadOlder,
                    modifier = itemModifier,
                )
            }
        }
    }) {
        AnimatedVisibility(
            visible = showJumpButton,
            enter = fadeIn(deskTween(180)) + slideInVertically(deskTween(180)) { it / 3 },
            exit = fadeOut(deskTween(140)) + slideOutVertically(deskTween(140)) { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = (bottomPadding - 6.dp).coerceAtLeast(12.dp)),
        ) {
            com.deskone.ui.components.WindowGlass(
                shape = RoundedCornerShape(99.dp),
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
