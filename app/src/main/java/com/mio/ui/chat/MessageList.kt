package com.mio.ui.chat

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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.ChatMessage
import com.mio.core.model.ChatThread
import com.mio.core.model.MessageRole
import com.mio.core.model.SendState
import com.mio.motion.deskTween
import com.mio.state.visibleMessagesForWindow
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** 首次打开或恢复跟随到底部时把尾项滚到视口底部使用的足够大偏移；LazyList 会自动夹到真实最大滚动位置。 */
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
    onPositioned: () -> Unit,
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
    // 浏览器截图：进程内 store 按 threadId 存；再按 capture.threadId 过滤并按 id 去重，交给对应的工具详情。
    val capturesByThread by graph.browserCaptures.captures.collectAsState()
    val captures = if (!com.mio.state.Preference.Captures.enabled) emptyList() else remember(capturesByThread, threadId) { browserCapturesForThread(capturesByThread[threadId], threadId) }
    // 对话目录：从本地完整会话取用户提问（含本地旧历史，不受当前渲染窗口限制）；
    // 先筛出用户消息再建摘要，流式增量只改变助手消息，不会重复做全部提问的文本规整。
    val userMessages = remember(threadId, thread.messages) { thread.messages.filter { it.role == MessageRole.USER } }
    val outline = remember(userMessages) { buildChatOutline(userMessages) }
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
    // 用户手动展开/收起计数：折叠让位动画期间暂缓程序化追底，避免追底弹簧推动与列表内部回填互相干扰。
    val foldToggleRevision by ChatStageFoldMemory.userToggleRevision.collectAsState()
    // 整轮运行状态：回复动作栏据此区分“本轮结束后可原生分叉”与可点击态，不再随某次 attempt 结束闪进闪出。
    val runningThreads by graph.agent.runningThreads.collectAsState()
    val threadRunning = threadId in runningThreads
    val queuedInputs by graph.agent.queuedInputs.collectAsState()
    val lastThreadMessageId = thread.messages.lastOrNull()?.id
    val reasoning = com.mio.state.Preference.Reasoning.value
    val tools = com.mio.state.Preference.Tools.value
    val combine = com.mio.state.Preference.Combine.enabled
    val built = remember(reasoning, tools, combine, threadId, messages, lastThreadMessageId, project, captures, historyBar, foldRevision, threadRunning) {
        buildChatListItems(
            messages = messages,
            lastThreadMessageId = lastThreadMessageId,
            project = project,
            captures = captures, combine = combine, reasoningMode = reasoning, toolMode = tools,
            historyBar = historyBar,
            threadRunning = threadRunning,
            motionOf = { message, stage -> ChatStageFoldMemory.motion(threadId, message, stage) },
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
            ChatAnimationMemory.primeUnits(threadId, message.id, restoredMotionKeys(message))
        }
        true
    }
    if (!animationMemoryReady) return

    val shell by graph.shell.state.collectAsState()
    val target = shell.messageTarget?.takeIf { it.threadId == threadId }
    // 长生命周期滚动循环/连接只捕获稳定 State，搜索目标变化后不会继续按首次组合时的旧引用判断。
    val latestTarget by rememberUpdatedState(target)
    val saved = remember(threadId) { ChatScrollMemory.get(threadId) }
    val initialHit = remember(threadId) { target?.let { hit -> firstIndexByMessage[hit.messageId] } }
    val listState = remember(threadId) {
        if (initialHit != null) LazyListState(initialHit, 0)
        else if (saved?.follow != false && listItems.isNotEmpty()) LazyListState(listItems.lastIndex, BOTTOM_SCROLL_OFFSET)
        else LazyListState(
            resolveScrollRestoreIndex(saved?.key, saved?.index ?: 0, listItems),
            (saved?.offset ?: 0).coerceAtLeast(0),
        )
    }
    // 目录 / 搜索定位后的目标高亮：记录目标消息 id 与触发计数，连续定位同一消息也能重新亮一次。
    var locateHighlight by remember(threadId) { mutableStateOf(ChatItemHighlight(null, 0)) }
    val scope = rememberCoroutineScope()
    var follow by remember(threadId) { mutableStateOf(initialHit == null && (saved?.follow ?: true)) }
    val latestItems by rememberUpdatedState(listItems)
    // 程序化滚动计数：追底弹簧与锚点恢复可能短暂重叠，用计数而不是布尔值，旧任务收尾不会清掉新任务的状态。
    val autoScrollDepth = remember(threadId) { mutableIntStateOf(0) }
    val followJob = remember(threadId) { arrayOfNulls<Job>(1) }
    // 首次打开或上次离开时正跟随底部的会话：先一次性瞬移到真实底部，再进入连续跟随。
    // 否则会从保存的顶部/默认第一条开始，被追底弹簧一路“滚过”整段历史（含离开期间新长出的内容）。
    var initialTailPending by remember(threadId) { mutableStateOf(initialHit == null && follow) }
    // 用户折叠/展开后的追底保护窗口：折叠瞬间先停掉正在跑的追底弹簧，等列表让位动画结束再看真实尾部距离决定是否继续。
    // 纯折叠/展开在底部时距离为 0，不会触发滚动；期间新到的流式内容会在窗口结束后补上；用户手动上翻仍以 follow=false 为准。
    var foldGuardActive by remember(threadId) { mutableStateOf(false) }
    // 每个会话进入组合时以当前计数为基线：切回旧会话不会被别的会话此前的折叠误触发保护窗口。
    val observedFoldToggle = remember(threadId) { mutableStateOf(foldToggleRevision) }
    // 一次“加载更早”的锚点请求：记录发起时的首可见消息锚点与列表形态，加载成功后据此恢复不跳。
    var pendingAnchor by remember(threadId) { mutableStateOf<PendingAnchorRequest?>(null) }
    // 首次进入线程时先不武装自动加载：等初始定位（默认追底/恢复位置）落定后，只有离开顶部再回到顶部才自动翻页，
    // 避免打开会话的瞬间就被顶部触发加载。
    val autoLoadArmed = remember(threadId) { mutableStateOf(false) }
    fun cancelFollow() {
        followJob[0]?.cancel()
        followJob[0] = null
    }

    /** 当前一帧尾部布局快照：每帧直接读真实布局，不在内容信号里缓存旧值。 */
    fun currentTailLayout(): ChatTailLayout {
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull()
        return ChatTailLayout(
            canScrollForward = listState.canScrollForward,
            totalItemsCount = layout.totalItemsCount,
            lastVisibleIndex = last?.index,
            lastVisibleOffset = last?.offset,
            lastVisibleSize = last?.size,
            viewportHeight = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(0),
            viewportEndOffset = layout.viewportEndOffset,
            afterContentPadding = layout.afterContentPadding,
        )
    }

    /**
     * 启动连续追底弹簧：一次连续追底复用同一个 `scroll` 会话与速度，不因每个 token / 每次布局变化重启。
     * 每帧读取最新尾部距离交给 [ChatFollowMotion]，新内容把目标推远时承接上一帧速度继续滚；
     * 手指触碰会由嵌套滚动先行取消，`follow=false`、折叠保护窗口或搜索定位期间不启动。
     */
    fun startFollow() {
        if (!follow || foldGuardActive || initialTailPending || latestTarget != null) return
        if (latestItems.isEmpty()) return
        if (followJob[0]?.isActive == true) return
        val job = scope.launch {
            autoScrollDepth.intValue += 1
            try {
                listState.scroll {
                    val motion = ChatFollowMotion()
                    var previousFrame = withFrameNanos { it }
                    while (follow && listState.canScrollForward) {
                        var moved = 0f
                        withFrameNanos { now ->
                            val gap = chatTailGapPx(currentTailLayout())
                            val delta = motion.advance(gap, now - previousFrame)
                            previousFrame = now
                            if (delta > 0f) moved = scrollBy(delta)
                        }
                        if (moved <= 0f) break
                    }
                }
            } finally {
                autoScrollDepth.intValue = (autoScrollDepth.intValue - 1).coerceAtLeast(0)
            }
        }
        followJob[0] = job
        job.invokeOnCompletion { if (followJob[0] === job) followJob[0] = null }
    }

    // 用户手指一碰列表就立即停跟：NestedScroll 的 UserInput 比 isScrollInProgress 更早，可避免追底弹簧与拖动争抢。
    val userScrollConnection = remember(listState, threadId) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    follow = false
                    // 用户在加载期间主动滚动：放弃本次锚点恢复，把滚动控制权交给用户，避免加载完成时把人拽回去。
                    pendingAnchor = null
                    cancelFollow()
                }
                return Offset.Zero
            }
        }
    }
    val firstPage = androidx.compose.runtime.key(threadId, listItems.isEmpty()) {
        androidx.compose.runtime.produceState(false) {
            val anchor = listState.firstVisibleItemIndex
            val start = (anchor - 12).coerceAtLeast(0)
            val end = (anchor + 12).coerceAtMost(listItems.size)
            for (index in start until end) {
                val report = listItems[index] as? ChatStageReportItem ?: continue
                if (!report.streaming) com.mio.ui.components.MarkdownParseCache.prepare(report.block.text)
            }
            value = true
        }
    }
    LaunchedEffect(threadId, listItems.isEmpty(), firstPage.value) {
        if (!firstPage.value) return@LaunchedEffect
        if (listItems.isEmpty()) return@LaunchedEffect
        if (!initialTailPending) {
            withFrameNanos { }
            onPositioned()
            return@LaunchedEffect
        }
        withFrameNanos { }
        if (!follow || latestTarget != null) {
            initialTailPending = false
            onPositioned()
            return@LaunchedEffect
        }
        val lastIndex = latestItems.lastIndex
        if (lastIndex >= 0) {
            cancelFollow()
            autoScrollDepth.intValue += 1
            try {
                listState.scrollToItem(lastIndex, BOTTOM_SCROLL_OFFSET)
            } finally {
                autoScrollDepth.intValue = (autoScrollDepth.intValue - 1).coerceAtLeast(0)
            }
        }
        initialTailPending = false
        onPositioned()
        if (follow) startFollow()
    }
    DisposableEffect(threadId, listState) {
        onDispose {
            cancelFollow()
            // item 下标会随阶段展开/折叠变化：同时保存首可见 item 的稳定 key，切回时按 key 重新定位。
            val firstVisibleKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
            if (firstVisibleKey != null) ChatScrollMemory.save(threadId, firstVisibleKey, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, follow)
        }
    }
    // 滚动状态处理用户意图：程序化追底自身的滚动不回写跟随选择；用户拖动/惯性结束回到真正底部才恢复跟随。
    // 同时观察程序化计数，用户中途打断追底弹簧时即使 isScrollInProgress 一直为 true，也能识别为手动滚动。
    LaunchedEffect(listState, threadId) {
        var manualScroll = false
        snapshotFlow {
            Triple(listState.isScrollInProgress, autoScrollDepth.intValue > 0, listState.canScrollForward)
        }.collect { (scrolling, programmatic, canScrollForward) ->
            if (scrolling && !programmatic) {
                manualScroll = true
                follow = false
                pendingAnchor = null
            } else if (!scrolling && manualScroll) {
                manualScroll = false
                follow = !canScrollForward
            }
        }
    }
    // 用户手动展开/收起：先取消正在跑的追底弹簧，覆盖 animateItem 让位动画（240ms）后再按真实尾部距离恢复。
    // 折叠本身不制造虚假追底：纯折叠后已经贴底、距离为 0 时不会滚动；展开且 not follow 时保持原锚点。
    LaunchedEffect(foldToggleRevision, threadId) {
        if (foldToggleRevision == observedFoldToggle.value) return@LaunchedEffect
        observedFoldToggle.value = foldToggleRevision
        cancelFollow()
        foldGuardActive = true
        delay(FollowScrollFoldGuardMillis)
        foldGuardActive = false
        if (follow && !listState.isScrollInProgress && listState.canScrollForward) {
            withFrameNanos { }
            if (follow && !listState.isScrollInProgress) startFollow()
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
        cancelFollow()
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
            } else if (autoLoadArmed.value && target == null && !foldGuardActive) {
                // 折叠/展开让位动画期间不因“内容变短被夹回顶部”误触发翻页；纯折叠不产生任何程序化滚动/加载。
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
        autoScrollDepth.intValue += 1
        try {
            // 先把锚点消息放到内容区顶部，再按它相对内容区顶部的旧位移滚回去：
            // 新加载的更早 item 填在它上方，用户正在看的那条消息在屏幕上的位置保持不变。
            listState.scrollToItem(index, 0)
            if (anchor.topOffsetPx != 0) {
                listState.scroll { scrollBy(-anchor.topOffsetPx.toFloat()) }
            }
        } finally {
            autoScrollDepth.intValue = (autoScrollDepth.intValue - 1).coerceAtLeast(0)
        }
    }

    // ── 跟随底部 ────────────────────────────────────────────────────────────────
    val last = messages.lastOrNull()
    // 追底信号只看“真实尾部变化”（最后消息内容/思考/块增量/工具结果/发送与流式状态/新消息/新截图），
    // 不含 listItems 数量或末尾 key：折叠/展开等纯 item 增删不会凭空把正在跑的追底弹簧重新拉起，保持当前锚点不动。
    val followSignal = chatFollowSignal(messages, captures)
    // 暂停追底基线：手动上滑或跳转定位停跟后，尾部出现新消息 / 流式增量 / 新截图时显示“有新消息”提示；
    // 基线只看尾部标记、不含消息总数，所以向上加载更早分页（只在列表前面塞消息）不会被误报成新消息。
    var pausedTail by remember(threadId) { mutableStateOf<ChatTailMarker?>(null) }
    LaunchedEffect(threadId, follow) {
        if (follow) pausedTail = null else if (pausedTail == null) pausedTail = followSignal.tailMarker()
    }
    val hasNewContentWhilePaused = chatHasNewContentWhilePaused(pausedTail, followSignal)
    val autoFollow = com.mio.state.Preference.Follow.enabled
    LaunchedEffect(followSignal, threadId, autoFollow) {
        if (!autoFollow) {
            cancelFollow()
            follow = false
            return@LaunchedEffect
        }
        // 从搜索结果继续发言时恢复跟随，异步排版暂时填不满屏幕时则保留定位。
        if (last?.sendState == SendState.SENDING && target == null) follow = true
        if (follow) {
            withFrameNanos { }
            if (follow) startFollow()
        }
    }
    // 连续追底的启动条件：只有当用户仍想跟随、没在手动滚动/拖拽、且当前布局确实还有底部距离时才启动。
    // 每帧真实布局都会驱动这里重算：异步排版、Markdown 重排、视口变化、尾栏出现都会自然被读到，不依赖尾项 key 是否变化。
    LaunchedEffect(listState, threadId) {
        snapshotFlow {
            val followingNow = follow
            val scrolling = listState.isScrollInProgress
            val programmatic = autoScrollDepth.intValue > 0
            if (!followingNow || initialTailPending || (scrolling && !programmatic)) 0f else chatTailGapPx(currentTailLayout())
        }.collect { gap ->
            if (gap > 0f) startFollow()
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
        // 搜索/跳转定位不是“跟随底部”：所有分支先停跟并取消追底弹簧；目标失效时也保持停跟，避免之后从顶部飞滚。
        follow = false
        cancelFollow()
        val index = targetIndex
        if (index != null) {
            autoScrollDepth.intValue += 1
            try {
                listState.scrollToItem(index)
            } finally {
                autoScrollDepth.intValue = (autoScrollDepth.intValue - 1).coerceAtLeast(0)
            }
            // 目录 / 搜索定位成功后短暂高亮目标消息，帮助用户在长对话里找到落点。
            locateHighlight = ChatItemHighlight(hit.messageId, locateHighlight.tick + 1)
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
    // 动画规格只在进入列表时创建一次：重组时复用同一实例，不扰动正在进行的入场 / 让位动画。
    val itemFadeIn = remember { tween<Float>(ChatEntranceMillis, easing = ChatMotionEase) }
    val itemPlacement = remember { tween<IntOffset>(ChatRevealEnterMillis, easing = ChatMotionEase) }

    com.mio.ui.components.WindowScene(Modifier.fillMaxSize(), body = {
        if (firstPage.value) androidx.compose.runtime.key(threadId) {
            LazyColumn(
                state = listState,
                modifier = Modifier.align(Alignment.Center).widthIn(max = 960.dp).fillMaxSize().nestedScroll(userScrollConnection),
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
                            // 所有消息单元自行从底部入场，只有历史分页栏单独淡入。
                            fadeInSpec = if (item.messageId == null) itemFadeIn else null,
                            // 插入/删除（加载更早、尾栏出现）时其余 item 平滑让位。
                            placementSpec = itemPlacement,
                            // 不使用退出淡出：Compose 1.11.4 的消失项坐标固定在旧视口位置、不跟随列表内部回填或滚动，
                            // 折叠收起时旧工具行幽灵会叠到阶段头上。直接移除即从根上消除叠影，入场和让位动画仍保留。
                            fadeOutSpec = null,
                        )
                    ChatItemView(
                        item = item,
                        actions = actions,
                        onLoadOlder = stableLoadOlder,
                        modifier = itemModifier,
                        highlight = locateHighlight,
                    )
                    if (item is ChatUserItem) {
                        val queued = item.message.clientMessageId in queuedInputs[threadId].orEmpty()
                        val waiting = queued || (threadRunning && item.messageId == lastThreadMessageId)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = waiting,
                            enter = androidx.compose.animation.EnterTransition.None,
                            exit = androidx.compose.animation.slideOutVertically(com.mio.motion.deskTween(190)) { -it } +
                                androidx.compose.animation.fadeOut(com.mio.motion.deskTween(160)) +
                                androidx.compose.animation.shrinkVertically(com.mio.motion.deskTween(200)),
                        ) {
                            StageEntrance(threadId, item.messageId, "waiting") {
                                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SubagentStatusDot(com.mio.state.SubagentTone.BUSY, 6.dp)
                                    Text(if (queued) "已排队 · 当前回复结束后发送" else "等待回复", color = palette.textMuted, fontSize = com.mio.theme.DeskType.caption)
                                }
                            }
                        }
                    }
                }
            }
        }
    }) {
        // 底部浮层与消息列同宽居中：回到底部 / 新消息提示居中，目录按钮靠右，均悬浮在列表区域内。
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 960.dp)
                .fillMaxWidth()
                .padding(bottom = (bottomPadding - 6.dp).coerceAtLeast(12.dp)),
        ) {
            AnimatedVisibility(
                visible = showJumpButton,
                enter = fadeIn(deskTween(180)) + slideInVertically(deskTween(180)) { it / 3 },
                exit = fadeOut(deskTween(140)) + slideOutVertically(deskTween(140)) { it / 3 },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                com.mio.ui.components.WindowGlass(
                    shape = RoundedCornerShape(99.dp),
                    modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable {
                        pendingAnchor = null
                        follow = true
                        cancelFollow()
                        startFollow()
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val jumpTint = if (hasNewContentWhilePaused) palette.accent else palette.textSecondary
                        Icon(Icons.Rounded.ArrowDownward, contentDescription = null, tint = jumpTint, modifier = Modifier.size(14.dp))
                        Text(if (hasNewContentWhilePaused) "有新消息" else "回到底部", color = jumpTint, fontSize = DeskType.detail)
                    }
                }
            }
            // 目录按钮放在消息列表浮层内（底部右侧，与回到底部按钮同高），不占顶栏与输入框；
            // 点击条目复用现有 shell.locateMessage → messageTarget 流程，可逐页加载更早历史后定位到对应提问。
            ChatOutlineControl(
                threadId = threadId,
                entries = outline,
                onJump = { messageId ->
                    pendingAnchor = null
                    follow = false
                    cancelFollow()
                    graph.shell.locateMessage(threadId, messageId)
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp),
            )
        }
    }
}
