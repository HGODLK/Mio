package com.deskone.ui.chat

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.data.browser.BrowserCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动追底触发源的纯逻辑测试：
 * - 折叠 / 展开（item 移除 / 新增）、分页条变化等纯 UI 结构变化不改变 [chatFollowSignal]，不会凭空重启追底弹簧；
 * - 流式文本/思考增量、新阶段/新块、工具状态/结果变化、新消息、流式结束、发送/中断状态、新截图仍会改变信号并正常追底；
 * - 连续追底每帧读取的真实尾部距离 [chatTailGapPx] 覆盖逐屏追赶、贴底、底部内边距、视口变化与内容不足一屏。
 */
class ChatFollowSignalTest {

    // ---------- 测试数据 ----------

    private fun user(id: String, content: String = "问", state: SendState = SendState.SENT) =
        ChatMessage(id = id, role = MessageRole.USER, content = content, sendState = state)

    private fun tool(
        id: String,
        status: ToolCallStatus = ToolCallStatus.RUNNING,
        result: String = "",
        argumentsJson: String = "{}",
        durationMs: Long = 0L,
        imageIds: List<String> = emptyList(),
    ) = ToolCallState(
        id = id, name = "web_search", argumentsJson = argumentsJson, status = status,
        result = result, durationMs = durationMs, imageIds = imageIds,
    )

    private fun reasoning(id: String, text: String = "思考", running: Boolean = false) =
        ReasoningBlock(id = id, text = text, running = running)

    private fun text(id: String, text: String = "正文") = TextBlock(id = id, text = text)

    private fun toolBlock(id: String, tool: ToolCallState = tool(id)) = ToolCallBlock(id = "tool:$id", tool = tool)

    private fun assistant(
        id: String,
        blocks: List<MessageContentBlock> = emptyList(),
        streaming: Boolean = false,
        content: String? = null,
        thinking: String? = null,
        toolCalls: List<ToolCallState>? = null,
        sendState: SendState = SendState.SENT,
        interrupted: Boolean = false,
        error: String? = null,
    ) = ChatMessage(
        id = id,
        role = MessageRole.ASSISTANT,
        content = content ?: blocks.filterIsInstance<TextBlock>().joinToString("\n\n") { it.text },
        thinking = thinking ?: blocks.filterIsInstance<ReasoningBlock>().joinToString("\n\n") { it.text },
        toolCalls = toolCalls ?: blocks.filterIsInstance<ToolCallBlock>().map { it.tool },
        blocks = blocks,
        streaming = streaming,
        sendState = sendState,
        interrupted = interrupted,
        error = error,
    )

    private fun capture(id: String, threadId: String) = BrowserCapture(
        id = id, threadId = threadId, png = byteArrayOf(1, 2, 3),
        width = 1280, height = 800, fullWidth = 1280, fullHeight = 800,
        region = null, coordinateVersion = 1, createdAt = 1L,
    )

    // ---------- 折叠 / 展开不触发追底 ----------

    @Test fun foldAndExpandDoNotChangeFollowSignal() {
        val threadId = "follow-fold-thread"
        ChatStageFoldMemory.clearThread(threadId)
        try {
            val messages = listOf(
                user("u1", "帮我查一下"),
                assistant(
                    "a1",
                    listOf(
                        reasoning("r:1:0", "先搜索"),
                        toolBlock("c1", tool("c1", status = ToolCallStatus.SUCCESS, result = "已打开 Google")),
                        text("t:1:1", "可以，我刚刚打开了 Google 首页"),
                    ),
                ),
            )
            val captures = listOf(capture("cap-1", threadId))
            fun items(): List<ChatItem> = buildChatListItems(
                messages = messages,
                captures = captures,
                overrideOf = { messageId, stageId -> ChatStageFoldMemory.override(threadId, messageId, stageId) },
                everLiveOf = { messageId, stageId -> ChatStageFoldMemory.everLive(threadId, messageId, stageId) },
            ).items

            // 初始为展开态（例如运行中自动展开过）：思考行 + 工具行都在
            ChatStageFoldMemory.setOverride(threadId, "a1", "stage:r:1:0", true)
            val expanded = items()
            assertTrue(expanded.any { it is ChatStageReasoningItem })
            assertTrue(expanded.any { it is ChatStageToolGroupItem })
            assertEquals("m:a1#r:1:0", expanded.first { it is ChatStageReasoningItem }.key)
            val signalWhileExpanded = chatFollowSignal(messages, captures)

            // 用户在最底部点击收起：被移除的正是思考行 + 工具行（复现 bug 场景），列表 item 减少
            ChatStageFoldMemory.setOverride(threadId, "a1", "stage:r:1:0", false)
            val collapsed = items()
            val collapsedKeys = collapsed.map { it.key }.toSet()
            val removedKeys = expanded.map { it.key }.filter { it !in collapsedKeys }
            assertEquals(listOf("m:a1#r:1:0", "m:a1#tools:c1"), removedKeys)
            assertTrue(collapsed.none { it is ChatStageReasoningItem || it is ChatStageToolGroupItem })
            // 汇报正文、尾栏仍在，列表整体变短
            assertTrue(collapsed.any { it is ChatStageReportItem })
            assertEquals(expanded.size - 2, collapsed.size)

            // 关键断言：消息与截图完全没变，追底信号在“展开 → 收起”前后完全相同
            // → LaunchedEffect(followSignal) 不重启、不会凭空启动追底弹簧；纯折叠后是否继续跟随只由真实尾部距离决定。
            assertEquals(signalWhileExpanded, chatFollowSignal(messages, captures))
            // 暂停追底时折叠/展开同样不改变尾部标记，不会误触发“有新消息”提示
            assertFalse(
                chatHasNewContentWhilePaused(
                    signalWhileExpanded.tailMarker(),
                    chatFollowSignal(messages, captures),
                ),
            )

            // 再展开：item 重新增多，信号仍一致（展开同样不触发追底，停在原锚点）
            ChatStageFoldMemory.setOverride(threadId, "a1", "stage:r:1:0", true)
            assertEquals(expanded.map { it.key }, items().map { it.key })
            assertEquals(signalWhileExpanded, chatFollowSignal(messages, captures))

            // 分页条状态变化 / 运行中展开登记等纯 UI 状态同样不进入追底信号
            val withBar = buildChatListItems(messages, captures = captures, historyBar = HistoryBarUi.LoadMore).items
            val withoutBar = buildChatListItems(messages, captures = captures, historyBar = null).items
            assertNotEquals(withBar.map { it.key }, withoutBar.map { it.key })
            ChatStageFoldMemory.markLive(threadId, "a1", "stage:r:1:0")
            assertEquals(signalWhileExpanded, chatFollowSignal(messages, captures))
        } finally {
            ChatStageFoldMemory.clearThread(threadId)
        }
    }

    @Test fun signalIgnoresAssistantEmptyMessageUntilContentArrivesButNewMessageStillTriggers() {
        val u1 = user("u1", "问")
        val a1 = assistant("a1", listOf(text("t:1:1", "答")), streaming = false)
        val base = chatFollowSignal(listOf(u1, a1))
        // 新助手占位消息（空内容、流式中）出现：属于新消息 → 信号变化（滚动会定位到列表尾部；此时尚无新 item）
        val placeholder = assistant("a2", emptyList(), streaming = true)
        val withPlaceholder = chatFollowSignal(listOf(u1, a1, placeholder))
        assertNotEquals(base, withPlaceholder)
        // 首块到达 → 信号继续变化（流式首段追底）
        val firstBlock = placeholder.copy(blocks = listOf(reasoning("r:2:0", "想")), thinking = "想")
        assertNotEquals(withPlaceholder, chatFollowSignal(listOf(u1, a1, firstBlock)))
    }

    // ---------- 流式内容 / 新块 / 工具更新仍触发追底 ----------

    @Test fun streamingContentDeltasStillChangeFollowSignal() {
        val u1 = user("u1", "查一下")
        val running = tool("c1", status = ToolCallStatus.RUNNING)
        val streaming = assistant("a1", listOf(reasoning("r:1:0", "先想", running = true), toolBlock("c1", running)), streaming = true)
        val base = chatFollowSignal(listOf(u1, streaming))

        // 工具状态 / 结果 / 耗时变化（同一块更新）
        val finishedTool = tool("c1", status = ToolCallStatus.SUCCESS, result = "打开成功", durationMs = 120L)
        val toolFinished = streaming.copy(blocks = listOf(reasoning("r:1:0", "先想"), toolBlock("c1", finishedTool)), toolCalls = listOf(finishedTool))
        val signalFinished = chatFollowSignal(listOf(u1, toolFinished))
        assertNotEquals(base, signalFinished)

        // 同一阶段追加汇报正文（新 TextBlock）
        val withText = toolFinished.copy(
            blocks = toolFinished.blocks + text("t:1:1", "可以，我刚刚"),
            content = "可以，我刚刚",
        )
        val signalWithText = chatFollowSignal(listOf(u1, withText))
        assertNotEquals(signalFinished, signalWithText)

        // 同一 TextBlock 流式变长
        val textLonger = withText.copy(
            blocks = listOf(reasoning("r:1:0", "先想"), toolBlock("c1", finishedTool), text("t:1:1", "可以，我刚刚打开了 Google 首页")),
            content = "可以，我刚刚打开了 Google 首页",
        )
        val signalTextLonger = chatFollowSignal(listOf(u1, textLonger))
        assertNotEquals(signalWithText, signalTextLonger)

        // 仅块内容变了、聚合字段尚未跟上时也要触发（块指纹变化）
        val onlyBlockGrew = withText.copy(blocks = listOf(reasoning("r:1:0", "先想"), toolBlock("c1", finishedTool), text("t:1:1", "可以，我刚刚打开了 Google 首页")))
        assertNotEquals(signalWithText, chatFollowSignal(listOf(u1, onlyBlockGrew)))

        // 思考块流式变长 / running 变化
        val thinkingLonger = streaming.copy(blocks = listOf(reasoning("r:1:0", "先想一想再搜索"), toolBlock("c1", running)))
        assertNotEquals(base, chatFollowSignal(listOf(u1, thinkingLonger)))
        val reasoningDone = streaming.copy(blocks = listOf(reasoning("r:1:0", "先想", running = false), toolBlock("c1", running)))
        assertNotEquals(base, chatFollowSignal(listOf(u1, reasoningDone)))

        // 新阶段开始：末尾追加新的 ReasoningBlock（流式进入下一阶段）
        val nextStage = textLonger.copy(
            blocks = textLonger.blocks + reasoning("r:1:3", "再确认", running = true),
            thinking = "先想\n\n再确认",
        )
        assertNotEquals(signalTextLonger, chatFollowSignal(listOf(u1, nextStage)))

        // 追加新工具块（同阶段或新阶段的工具组变化）
        val newTool = textLonger.copy(
            blocks = textLonger.blocks + toolBlock("c2", tool("c2", status = ToolCallStatus.RUNNING)),
            toolCalls = listOf(finishedTool, tool("c2", status = ToolCallStatus.RUNNING)),
        )
        assertNotEquals(signalTextLonger, chatFollowSignal(listOf(u1, newTool)))

        // 状态相同但结果变长 / 看图 imageIds 到达 / 参数或耗时变化都算尾部变化
        val successNoResult = toolFinished.copy(blocks = listOf(reasoning("r:1:0", "先想"), toolBlock("c1", tool("c1", status = ToolCallStatus.SUCCESS))))
        assertNotEquals(signalFinished, chatFollowSignal(listOf(u1, successNoResult)))
        val imageReady = streaming.copy(blocks = listOf(reasoning("r:1:0", "先想"), toolBlock("c1", tool("c1", status = ToolCallStatus.RUNNING, imageIds = listOf("img-1")))))
        assertNotEquals(base, chatFollowSignal(listOf(u1, imageReady)))
        val argsLonger = streaming.copy(blocks = listOf(reasoning("r:1:0", "先想"), toolBlock("c1", tool("c1", status = ToolCallStatus.RUNNING, argumentsJson = "{\"q\":\"google\"}"))))
        assertNotEquals(base, chatFollowSignal(listOf(u1, argsLonger)))

        // 同值重建（新实例）信号相等，不重复追底
        assertEquals(base, chatFollowSignal(listOf(user("u1", "查一下"), streaming.copy())))
    }

    @Test fun legacyAggregateFieldsStillChangeFollowSignal() {
        val u1 = user("u1")
        // 没有 blocks 的旧记录：正文 / 思考 / 工具结果都只体现在聚合字段
        val legacy = assistant(
            "old", emptyList(), streaming = true,
            content = "旧正文", thinking = "旧思考", toolCalls = listOf(tool("c9", status = ToolCallStatus.RUNNING, result = "旧结果")),
        )
        val base = chatFollowSignal(listOf(u1, legacy))
        assertNotEquals(base, chatFollowSignal(listOf(u1, legacy.copy(content = "旧正文变长了一些"))))
        assertNotEquals(base, chatFollowSignal(listOf(u1, legacy.copy(thinking = "旧思考变长了"))))
        val grownResult = legacy.copy(toolCalls = listOf(tool("c9", status = ToolCallStatus.RUNNING, result = "旧结果变长了")))
        assertNotEquals(base, chatFollowSignal(listOf(u1, grownResult)))
    }

    // ---------- 新消息 / 流式结束 / 发送与错误状态仍触发追底 ----------

    @Test fun newMessagesStreamingEndAndStateChangesStillChangeFollowSignal() {
        val u1 = user("u1", "问")
        val a1 = assistant("a1", listOf(text("t:1:1", "答")), streaming = true)
        val base = chatFollowSignal(listOf(u1, a1))

        // 发送新消息：列表追加乐观用户消息（SENDING）
        val u2 = user("u2", "再问", SendState.SENDING)
        val withUser = chatFollowSignal(listOf(u1, a1, u2))
        assertNotEquals(base, withUser)

        // 发送状态变化 SENDING → SENT（用户消息保持末条时）
        assertNotEquals(withUser, chatFollowSignal(listOf(u1, a1, u2.copy(sendState = SendState.SENT))))
        // 发送失败 / 编辑重试内容变化
        assertNotEquals(withUser, chatFollowSignal(listOf(u1, a1, u2.copy(sendState = SendState.FAILED))))
        assertNotEquals(withUser, chatFollowSignal(listOf(u1, a1, u2.copy(content = "再问一次，补充更多上下文"))))

        // 流式结束：streaming true → false（尾栏 / 交付 item 随之出现）→ 追底
        val done = a1.copy(streaming = false)
        assertNotEquals(base, chatFollowSignal(listOf(u1, done)))

        // 中断状态变化
        assertNotEquals(base, chatFollowSignal(listOf(u1, a1.copy(interrupted = true))))

        // 错误文本出现 / 变长（即使还没有对应 ErrorBlock）
        val withError = a1.copy(error = "网络断开")
        assertNotEquals(base, chatFollowSignal(listOf(u1, withError)))
        assertNotEquals(chatFollowSignal(listOf(u1, withError)), chatFollowSignal(listOf(u1, a1.copy(error = "网络断开，正在重试"))))

        // 空会话与有消息不同（初始化由 effect 首帧负责）
        assertNotEquals(chatFollowSignal(emptyList()), chatFollowSignal(listOf(u1)))
    }

    // ---------- 浏览器截图到达仍触发追底 ----------

    @Test fun newCaptureChangesFollowSignalAndOtherThreadCaptureDoesNot() {
        val threadId = "follow-cap-thread"
        val messages = listOf(user("u1"), assistant("a1", listOf(text("t:1:1", "截图好了")), streaming = true))
        val c1 = capture("cap-1", threadId)
        val c2 = capture("cap-2", threadId)
        val other = capture("cap-other", "another-thread")

        val none = chatFollowSignal(messages, browserCapturesForThread(emptyList(), threadId))
        val one = chatFollowSignal(messages, browserCapturesForThread(listOf(c1), threadId))
        assertNotEquals(none, one)

        // 同一批截图重建 / 重新收集：信号一致 → 不重复追底
        assertEquals(one, chatFollowSignal(messages, browserCapturesForThread(listOf(c1), threadId)))

        // 新截图到达（本会话）→ 信号变化 → follow=true 时滚到底部露出截图组
        val two = chatFollowSignal(messages, browserCapturesForThread(listOf(c1, c2), threadId))
        assertNotEquals(one, two)

        // 其它会话的截图到达：本会话过滤结果不变 → 不触发、不串图
        val filtered = browserCapturesForThread(listOf(c1, other), threadId)
        assertEquals(listOf(c1), filtered)
        assertEquals(one, chatFollowSignal(messages, filtered))

        // 容量淘汰最旧截图：末张 id 变化 → 信号变化（尾项内容有变化）
        val evicted = browserCapturesForThread(listOf(c1, c2, capture("cap-3", threadId)), threadId).filter { it.id != "cap-1" }
        assertNotEquals(two, chatFollowSignal(messages, evicted))

        // 截图被清空 / 被淘汰
        assertNotEquals(one, chatFollowSignal(messages, emptyList()))
        // 同一张截图（同 id）重复出现会被 browserCapturesForThread 去重，信号与单张一致
        assertEquals(one, chatFollowSignal(messages, browserCapturesForThread(listOf(c1, c1), threadId)))
    }

    // ---------- 手动上滑暂停追底后的新消息提示 ----------

    @Test fun pausedBaselineIgnoresOlderHistoryPrependButDetectsNewTailContent() {
        val oldQuestion = user("old-q", "更早的问题")
        val oldAnswer = assistant("old-a", listOf(text("t-old", "更早的回答")))
        val q1 = user("q1", "当前问题")
        val streaming = assistant("a1", listOf(text("t-1", "回答中")), streaming = true)
        val baseline = chatFollowSignal(listOf(q1, streaming))

        // 跟随中（没有暂停基线）与刚停跟但尾部未变化时都不显示提示
        assertFalse(chatHasNewContentWhilePaused(null, baseline))
        val paused = baseline.tailMarker()
        assertFalse(chatHasNewContentWhilePaused(paused, baseline))

        // 向上加载更早历史：消息总数增加但尾部标记不变，不误报“有新消息”
        val withOlder = chatFollowSignal(listOf(oldQuestion, oldAnswer, q1, streaming))
        assertNotEquals(baseline, withOlder)
        assertEquals(paused, withOlder.tailMarker())
        assertFalse(chatHasNewContentWhilePaused(paused, withOlder))

        // 同一条助手回复继续流式变长 / 流式结束：尾部变化 → 提示新消息
        val longer = streaming.copy(blocks = listOf(text("t-1", "回答变长了")), content = "回答变长了")
        assertTrue(chatHasNewContentWhilePaused(paused, chatFollowSignal(listOf(q1, longer))))
        val done = longer.copy(streaming = false)
        assertTrue(chatHasNewContentWhilePaused(paused, chatFollowSignal(listOf(q1, done))))

        // 追加新提问 / 新助手占位：提示新消息
        val q2 = user("q2", "再问一个")
        assertTrue(chatHasNewContentWhilePaused(paused, chatFollowSignal(listOf(q1, done, q2))))
        val a2 = assistant("a2", emptyList(), streaming = true)
        assertTrue(chatHasNewContentWhilePaused(paused, chatFollowSignal(listOf(q1, done, a2))))
    }

    @Test fun pausedBaselineDetectsNewCaptureAndIgnoresOtherThreadCapture() {
        val threadId = "pause-hint-thread"
        val messages = listOf(user("q1", "问"), assistant("a1", listOf(text("t-1", "答"))))
        val baseline = chatFollowSignal(messages, browserCapturesForThread(emptyList(), threadId))
        val paused = baseline.tailMarker()

        // 本会话新截图到达算尾部新内容
        val cap = capture("cap-pause", threadId)
        assertTrue(
            chatHasNewContentWhilePaused(
                paused,
                chatFollowSignal(messages, browserCapturesForThread(listOf(cap), threadId)),
            ),
        )
        // 其它会话的截图与本会话无关，不触发提示
        val other = capture("cap-other", "pause-other-thread")
        val filtered = browserCapturesForThread(listOf(other), threadId)
        assertEquals(baseline, chatFollowSignal(messages, filtered))
        assertFalse(chatHasNewContentWhilePaused(paused, chatFollowSignal(messages, filtered)))
    }

    // ---------- 连续追底每帧读取的真实尾部距离 ----------

    private fun tailLayout(
        canScrollForward: Boolean = true,
        totalItems: Int = 12,
        lastIndex: Int? = 11,
        lastOffset: Int? = 600,
        lastSize: Int? = 120,
        viewportHeight: Int = 800,
        viewportEndOffset: Int = 800,
        afterContentPadding: Int = 96,
    ) = ChatTailLayout(
        canScrollForward = canScrollForward,
        totalItemsCount = totalItems,
        lastVisibleIndex = lastIndex,
        lastVisibleOffset = lastOffset,
        lastVisibleSize = lastSize,
        viewportHeight = viewportHeight,
        viewportEndOffset = viewportEndOffset,
        afterContentPadding = afterContentPadding,
    )

    @Test fun tailGapReadsRealTailDistanceInsteadOfCachedTailIdentity() {
        // 尾项已可见且还能向下滚动：真实距离 = 尾项底边 + 底部内边距 − 视口末端。
        assertEquals(16f, chatTailGapPx(tailLayout()), 0.001f)
        // 流式汇报在同一尾项里异步变高：偏移不变、高度增长直接反映为更大的距离。
        assertEquals(136f, chatTailGapPx(tailLayout(lastSize = 240)), 0.001f)
        // 尾栏出现、截图到达、折叠换尾项都不需要缓存旧身份：读到哪一项就用哪一项的真实位置。
        assertEquals(
            4f,
            chatTailGapPx(tailLayout(totalItems = 11, lastIndex = 10, lastOffset = 700, lastSize = 80, afterContentPadding = 24, viewportEndOffset = 800)),
            0.001f,
        )
        // 已经贴底或内容不足以滚动：一律为 0，不请求滚动帧，也不会在纯折叠后凭空滚动。
        assertEquals(0f, chatTailGapPx(tailLayout(canScrollForward = false, lastOffset = 880)), 0.001f)
        assertEquals(0f, chatTailGapPx(tailLayout(lastOffset = 560, lastSize = 100, afterContentPadding = 96)), 0.001f)
    }

    @Test fun tailGapChasesViewportByViewportUntilLastItemIsVisible() {
        // 最后一项还在屏外：不论可见尾项多靠上，都先按一整屏的距离逐屏追赶，不跳过屏外消息。
        assertEquals(800f, chatTailGapPx(tailLayout(lastIndex = 8, lastOffset = 200, lastSize = 80)), 0.001f)
        // 视口缩小 / 分栏变化后按新的视口高度追赶；最后一项已可见时按新的视口末端重算真实距离。
        assertEquals(700f, chatTailGapPx(tailLayout(lastIndex = 8, viewportHeight = 700, viewportEndOffset = 700)), 0.001f)
        assertEquals(116f, chatTailGapPx(tailLayout(viewportHeight = 700, viewportEndOffset = 700)), 0.001f)
        // 底部内边距随输入区/安全区变化：距离同步变化，仍不足一屏时夹回 0。
        assertEquals(60f, chatTailGapPx(tailLayout(afterContentPadding = 140)), 0.001f)
        assertEquals(0f, chatTailGapPx(tailLayout(afterContentPadding = 60)), 0.001f)
        // 空列表 / 尚未布局 / 尾项数据缺失：等待下一帧，不用假距离驱动滚动。
        assertEquals(0f, chatTailGapPx(tailLayout(totalItems = 0, lastIndex = null)), 0.001f)
        assertEquals(0f, chatTailGapPx(tailLayout(lastIndex = null)), 0.001f)
        assertEquals(0f, chatTailGapPx(tailLayout(lastOffset = null)), 0.001f)
        assertEquals(0f, chatTailGapPx(tailLayout(lastSize = null)), 0.001f)
    }

    @Test fun foldGuardConstantCoversPlacementAnimation() {
        // 折叠保护窗口必须覆盖 animateItem placement（240ms）与 fadeOut（180ms），并留出至少一帧余量。
        assertTrue(FollowScrollFoldGuardMillis >= ChatRevealEnterMillis + 50L)
        assertTrue(FollowScrollFoldGuardMillis >= ChatRevealExitMillis + 50L)
        // 保护窗口远小于用户可感知卡顿阈值前的“人为延迟”：只用于折叠瞬间，纯折叠不产生任何滚动。
        assertTrue(FollowScrollFoldGuardMillis <= 500L)
    }
}
