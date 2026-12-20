package com.deskone.ui.chat

import androidx.compose.ui.unit.dp
import com.deskone.core.model.ApprovalBlock
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ErrorBlock
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionBlock
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.data.browser.BrowserCapture
import com.deskone.data.browser.ScreenshotRegion
import com.deskone.state.ThreadHistoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * 对话列表 item 构建纯逻辑测试：按阶段拆分 item、收起阶段不生成过程 item、各形态的 topGap 连续、
 * 折叠记忆对展开的影响、卡片/中断/交付/尾栏/截图 item、分页条状态、消息 id → item 下标映射与滚动锚点恢复。
 */
class ChatItemsTest {

    // ---------- 测试数据 ----------

    private fun reasoning(id: String, text: String = "思考", running: Boolean = false) =
        ReasoningBlock(id = id, text = text, running = running)

    private fun text(id: String, text: String = "正文") = TextBlock(id = id, text = text)

    private fun toolBlock(
        id: String,
        name: String = "bash",
        status: ToolCallStatus = ToolCallStatus.SUCCESS,
        imageIds: List<String> = emptyList(),
        targetPath: String? = null,
    ) = ToolCallBlock(
        id = "tool:$id",
        tool = ToolCallState(
            id = id, name = name, argumentsJson = "{}", status = status,
            imageIds = imageIds, targetPath = targetPath,
        ),
    )

    private fun approvalBlock(id: String = "gate:g1") = ApprovalBlock(
        id = id,
        gate = SafetyGateState(id = "g1", toolCallId = "c1", toolName = "write", targetPath = "/a.txt", reason = "写入文件", diff = null),
    )

    private fun questionBlock(eventId: String = "q1") = QuestionBlock(
        id = "question:$eventId",
        gate = QuestionGateState(eventId = eventId, sessionId = "s1", question = "选哪个？"),
    )

    private fun errorBlock(id: String = "error:turn-1", message: String = "boom") = ErrorBlock(id = id, message = message)

    private fun user(
        id: String,
        content: String = "问",
        state: SendState = SendState.SENT,
        images: List<String> = emptyList(),
    ) = ChatMessage(id = id, role = MessageRole.USER, content = content, sendState = state, imageIds = images)

    private fun assistant(
        id: String,
        blocks: List<MessageContentBlock>,
        streaming: Boolean = false,
        interrupted: Boolean = false,
        modelId: String = "",
        inputTokens: Long? = null,
        outputTokens: Long? = null,
        nativeAnchor: String? = null,
        error: String? = null,
        safetyGate: SafetyGateState? = null,
        questionGate: QuestionGateState? = null,
    ) = ChatMessage(
        id = id,
        role = MessageRole.ASSISTANT,
        content = blocks.filterIsInstance<TextBlock>().joinToString("\n\n") { it.text },
        thinking = blocks.filterIsInstance<ReasoningBlock>().joinToString("\n\n") { it.text },
        toolCalls = blocks.filterIsInstance<ToolCallBlock>().map { it.tool },
        blocks = blocks,
        streaming = streaming,
        interrupted = interrupted,
        modelId = modelId,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        nativeAnchor = nativeAnchor,
        error = error,
        safetyGate = safetyGate,
        questionGate = questionGate,
    )

    private fun capture(
        id: String,
        threadId: String,
        createdAt: Long = 0L,
        region: ScreenshotRegion? = null,
        width: Int = 1280,
        height: Int = 800,
    ): BrowserCapture {
        val w = region?.width ?: width
        val h = region?.height ?: height
        return BrowserCapture(
            id = id, threadId = threadId, png = byteArrayOf(1, 2, 3),
            width = w, height = h, fullWidth = width, fullHeight = height,
            region = region, coordinateVersion = 1, createdAt = createdAt,
        )
    }

    /** 两阶段示例：阶段一 1 思考 + 2 工具 → 汇报一；阶段二 1 思考 + 1 工具 → 汇报二。 */
    private fun twoStageBlocks(): List<MessageContentBlock> = listOf(
        reasoning("r:1:0"), toolBlock("c1"), toolBlock("c2"), text("t:1:1", "第一段汇报"),
        reasoning("r:1:2"), toolBlock("c3"), text("t:1:3", "第二段汇报"),
    )

    private fun keysOf(result: ChatListBuildResult): List<String> = result.items.map { it.key }

    // ---------- 用户消息与基础 item ----------

    @Test fun foldingRetainsProcessRowsOnlyUntilExitCompletes() {
        val messages = listOf(assistant("a1", twoStageBlocks()))
        val closing = buildChatListItems(messages, overrideOf = { _, _ -> false }, motionOf = { _, _ -> false })
        val closed = buildChatListItems(messages, overrideOf = { _, _ -> false })
        val opening = buildChatListItems(messages, overrideOf = { _, _ -> true }, motionOf = { _, _ -> true })
        assertTrue(closing.items.any { it is ChatStageReasoningItem && it.foldMotion == false })
        assertTrue(closing.items.any { it is ChatStageToolGroupItem && it.foldMotion == false })
        assertTrue(closed.items.none { it is ChatStageReasoningItem || it is ChatStageToolGroupItem })
        assertEquals(keysOf(opening), keysOf(closing))
    }

    @Test fun userMessageBecomesSingleItemWithMessageGap() {
        val result = buildChatListItems(listOf(user("u1", "你好")))
        val item = result.items.single() as ChatUserItem
        assertEquals("m:u1", item.key)
        assertEquals("user-message", item.contentType)
        assertEquals(ChatItemSpacing.Message, item.topGap)
        assertEquals("u1", item.messageId)
        assertEquals("你好", item.message.content)
        assertTrue(item.builtInEntrance)
        assertTrue(result.liveStages.isEmpty())
    }

    @Test fun blankAssistantMessageProducesNoItems() {
        // 流式刚创建、还没有任何块：不生成空 item，避免占位和多余间距。
        assertTrue(buildChatListItems(listOf(assistant("a1", emptyList(), streaming = true))).items.isEmpty())
        assertTrue(buildChatListItems(listOf(assistant("a1", emptyList()))).items.isEmpty())
        // 只有模型 / Token 元信息、没有任何可见内容的空白助手消息：不再生成 meta-only 尾栏（元信息已移到模型选择器弹窗）。
        val metaOnly = buildChatListItems(
            listOf(assistant("a1", emptyList(), modelId = "deepseek-v4.1-flash", inputTokens = 10, outputTokens = 20)),
        )
        assertTrue(metaOnly.items.isEmpty())
    }

    // ---------- 按阶段拆分 ----------

    @Test fun assistantGalleryItemPrecedesReplyWithoutDoubleGap() {
        val messages = listOf(
            user("u1", "看图", images = listOf("img-a", "img-b")),
            assistant("a1", listOf(text("t:1:1", "看到了"))),
        )
        val result = buildChatListItems(messages)
        // Gallery 自身 item 以消息间距 20 开头；它内部的 LazyRow 自带 8dp 底部内边距，所以正文 item 的 topGap 为 0。
        assertEquals(listOf("m:u1", "m:a1:gallery", "m:a1#t:1:1", "m:a1:footer"), keysOf(result))
        assertEquals(listOf(20.dp, 20.dp, 0.dp, 6.dp), result.items.map { it.topGap })
        val gallery = result.items[1] as ChatAssistantGalleryItem
        assertEquals("assistant-gallery", gallery.contentType)
        assertEquals(listOf("img-a", "img-b"), gallery.imageIds)
        assertEquals("a1", gallery.messageId)
        assertTrue(gallery.builtInEntrance)
        // 上一条不是带图用户消息时不生成看图组 item
        val plain = buildChatListItems(listOf(user("u1", "纯文本"), assistant("a1", listOf(text("t:1:1", "答")))))
        assertTrue(plain.items.none { it is ChatAssistantGalleryItem })
    }

    @Test fun expandedStagesSplitIntoFineGrainedItemsWithContinuousGaps() {
        val result = buildChatListItems(
            messages = listOf(user("u1"), assistant("a1", twoStageBlocks(), nativeAnchor = "anchor-a1")),
            // 手动全部展开：模拟用户逐阶段点开
            overrideOf = { _, _ -> true },
        )
        assertEquals(
            listOf(
                "m:u1",
                "m:a1#stage:r:1:0#header", "m:a1#r:1:0", "m:a1#tools:c1", "m:a1#t:1:1",
                "m:a1#stage:r:1:2#header", "m:a1#r:1:2", "m:a1#tools:c3", "m:a1#t:1:3",
                "m:a1:footer",
            ),
            keysOf(result),
        )
        // 所有 key 唯一，contentType 按类型区分
        assertEquals(keysOf(result).size, keysOf(result).toSet().size)
        assertEquals(
            listOf(
                "user-message",
                "stage-header", "stage-reasoning", "stage-tool-group", "stage-report",
                "stage-header", "stage-reasoning", "stage-tool-group", "stage-report",
                "footer",
            ),
            result.items.map { it.contentType },
        )
        // 间距与 task-12 的 Column 间距一致：消息 20 → 头 6 → 思考后 4 → 组后 0 → 汇报后(下一阶段头) 8 → 尾栏 6
        assertEquals(
            listOf(
                20.dp,
                20.dp, 6.dp, 4.dp, 0.dp,
                8.dp, 6.dp, 4.dp, 0.dp,
                6.dp,
            ),
            result.items.map { it.topGap },
        )
        val headers = result.items.filterIsInstance<ChatStageHeaderItem>()
        assertEquals(2, headers.size)
        // 每个阶段头只统计本阶段
        assertEquals(1, headers[0].reasoningCount)
        assertEquals(2, headers[0].toolCount)
        assertEquals(1, headers[1].reasoningCount)
        assertEquals(1, headers[1].toolCount)
        assertTrue(headers[0].expanded && headers[1].expanded)
        assertFalse(headers[0].running || headers[1].running)
        assertEquals("stage:r:1:0", headers[0].stageId)
        assertEquals("stage:r:1:2", headers[1].stageId)

        val groups = result.items.filterIsInstance<ChatStageToolGroupItem>()
        assertEquals(listOf(listOf("c1", "c2"), listOf("c3")), groups.map { g -> g.tools.map { it.id } })
        assertEquals(listOf("tools:c1", "tools:c3"), groups.map { it.groupId })
        assertFalse(groups.any { it.viewedImages })

        val footer = result.items.last() as ChatFooterItem
        assertEquals("第一段汇报\n\n第二段汇报", footer.copyText)
        assertEquals("已完成回合可原生分叉", ReplyBranchState.READY, footer.branchState)
        assertEquals(ChatItemSpacing.Footer, footer.topGap)
        assertTrue(result.liveStages.isEmpty())
    }

    @Test fun completedMultiItemStagesCollapseByDefaultAndOmitProcessItems() {
        val result = buildChatListItems(messages = listOf(user("u1"), assistant("a1", twoStageBlocks())))
        // 两个阶段过程项都 > 1 且已完成：默认收起，思考 / 工具 item 根本不生成；汇报正文与头仍在。
        assertEquals(
            listOf(
                "m:u1",
                "m:a1#stage:r:1:0#header", "m:a1#t:1:1",
                "m:a1#stage:r:1:2#header", "m:a1#t:1:3",
                "m:a1:footer",
            ),
            keysOf(result),
        )
        val processKeys = result.items.filter {
            it is ChatStageReasoningItem || it is ChatStageToolGroupItem
        }
        assertTrue(processKeys.isEmpty())
        val headers = result.items.filterIsInstance<ChatStageHeaderItem>()
        assertTrue(headers.none { it.expanded })
        // 收起头 → 紧接汇报正文 8dp；下一阶段头 8dp；汇报 → 尾栏 6dp
        assertEquals(listOf(20.dp, 20.dp, 8.dp, 8.dp, 8.dp, 6.dp), result.items.map { it.topGap })
    }

    @Test fun singleProcessItemStageExpandsByDefaultAndOverrideCanCollapseIt() {
        val message = assistant("a1", listOf(reasoning("r:1:0"), text("t:1:1", "汇报")))
        val byDefault = buildChatListItems(listOf(message))
        assertEquals(
            listOf("m:a1#stage:r:1:0#header", "m:a1#r:1:0", "m:a1#t:1:1", "m:a1:footer"),
            keysOf(byDefault),
        )
        assertTrue((byDefault.items.first() as ChatStageHeaderItem).expanded)
        assertTrue(byDefault.items.any { it is ChatStageReasoningItem })

        // 用户手动收起：该阶段的思考 item 不再生成
        val collapsed = buildChatListItems(listOf(message), overrideOf = { _, _ -> false })
        assertEquals(listOf("m:a1#stage:r:1:0#header", "m:a1#t:1:1", "m:a1:footer"), keysOf(collapsed))
        assertFalse((collapsed.items.first() as ChatStageHeaderItem).expanded)
        assertTrue(collapsed.items.none { it is ChatStageReasoningItem })
    }

    @Test fun liveStageExpandsWithoutOverrideAndIsReportedForRemembering() {
        // 阶段一已完成（2 项），阶段二仍在运行：只有最后阶段因为运行中 / 流式默认展开。
        val blocks = listOf(
            reasoning("r:1:0"), toolBlock("c1"), text("t:1:1", "第一段汇报"),
            reasoning("r:1:2", running = true), toolBlock("c2", status = ToolCallStatus.RUNNING),
        )
        val result = buildChatListItems(listOf(assistant("a1", blocks, streaming = true)))
        val headers = result.items.filterIsInstance<ChatStageHeaderItem>()
        assertEquals(2, headers.size)
        assertFalse("已完成的阶段一默认收起", headers[0].expanded)
        assertTrue("运行中的阶段二默认展开", headers[1].expanded)
        assertTrue(headers[1].running)
        assertFalse(headers[0].running)
        // 阶段一的过程 item 不生成；阶段二的过程 item 正常生成
        assertTrue(result.items.none { it is ChatStageReasoningItem && it.block.id == "r:1:0" })
        assertTrue(result.items.any { it is ChatStageReasoningItem && it.block.id == "r:1:2" })
        assertTrue(result.items.none { it is ChatStageToolGroupItem && it.groupId == "tools:c1" })
        assertTrue(result.items.any { it is ChatStageToolGroupItem && it.groupId == "tools:c2" })
        assertEquals(listOf(LiveStageRef("a1", "stage:r:1:2")), result.liveStages)
        // 流式期间有可见内容就生成尾栏：复制取当前已输出正文，分叉在本轮运行中置灰。
        val footer = result.items.last() as ChatFooterItem
        assertEquals("m:a1:footer", footer.key)
        assertEquals("第一段汇报", footer.copyText)
        assertEquals("流式期间分叉等待本轮结束", ReplyBranchState.WAITING_FOR_TURN_END, footer.branchState)
        assertEquals(ChatItemSpacing.Footer, footer.topGap)
    }

    @Test fun everLiveStageStaysExpandedAfterCompletion() {
        // 同一条消息完成后（streaming=false）：阶段一、阶段二都曾运行过 → 记忆命中，过程 item 保留且不再 running。
        val blocks = twoStageBlocks()
        val stale = buildChatListItems(listOf(assistant("a1", blocks)), everLiveOf = { _, _ -> true })
        val headers = stale.items.filterIsInstance<ChatStageHeaderItem>()
        assertTrue(headers.all { it.expanded && !it.running })
        assertTrue(stale.items.any { it is ChatStageReasoningItem })
        assertEquals(4, stale.items.count { it is ChatStageReasoningItem || it is ChatStageToolGroupItem })
        assertTrue(stale.liveStages.isEmpty())

        // 只记得阶段一（先完成的那个）→ 只有阶段一保留展开
        val firstOnly = buildChatListItems(
            listOf(assistant("a1", blocks)),
            everLiveOf = { _, stageId -> stageId == "stage:r:1:0" },
        )
        val firstOnlyHeaders = firstOnly.items.filterIsInstance<ChatStageHeaderItem>()
        assertTrue(firstOnlyHeaders[0].expanded)
        assertFalse(firstOnlyHeaders[1].expanded)
        assertTrue(firstOnly.items.none { it is ChatStageReasoningItem && it.block.id == "r:1:2" })
    }

    @Test fun userCollapseWinsEvenWhileStageIsLive() {
        val blocks = listOf(reasoning("r:1:0"), toolBlock("c1"), text("t:1:1", "流式汇报"))
        val result = buildChatListItems(
            listOf(assistant("a1", blocks, streaming = true)),
            overrideOf = { _, _ -> false },
        )
        val header = result.items.filterIsInstance<ChatStageHeaderItem>().single()
        assertFalse(header.expanded)
        assertTrue(result.items.none { it is ChatStageReasoningItem || it is ChatStageToolGroupItem })
        assertEquals(listOf("m:a1#stage:r:1:0#header", "m:a1#t:1:1", "m:a1:footer"), keysOf(result))
        // 流式期间尾栏已出现：复制当前正文，分叉仍锁定到本轮结束。
        val footer = result.items.last() as ChatFooterItem
        assertEquals("流式汇报", footer.copyText)
        assertEquals(ReplyBranchState.WAITING_FOR_TURN_END, footer.branchState)
        // 运行中的最后阶段仍被登记 everLive（用户手动选择优先，不影响展开结果）
        assertEquals(listOf(LiveStageRef("a1", "stage:r:1:0")), result.liveStages)
    }

    @Test fun trailingRunningOnlyStageIsSingleHeaderItemWhenExpandedOrCollapsed() {
        val blocks = listOf(reasoning("r:1:0", running = true), toolBlock("c1"), toolBlock("c2"))
        val expanded = buildChatListItems(listOf(assistant("a1", blocks, streaming = true, nativeAnchor = "anchor-a1")))
        assertEquals(listOf("m:a1#stage:r:1:0#header", "m:a1#r:1:0", "m:a1#tools:c1", "m:a1:footer"), keysOf(expanded))
        assertEquals(listOf(20.dp, 6.dp, 4.dp, 6.dp), expanded.items.map { it.topGap })
        assertTrue((expanded.items.first() as ChatStageHeaderItem).running)
        assertEquals(listOf(LiveStageRef("a1", "stage:r:1:0")), expanded.liveStages)
        // 只有过程块、尚无正文：尾栏仍占位显示，复制置灰（copyText 为空），分叉锁定。
        val streamingFooter = expanded.items.last() as ChatFooterItem
        assertEquals("", streamingFooter.copyText)
        assertEquals(ReplyBranchState.READY, streamingFooter.branchState)

        // 同一条消息完成后用户把唯一阶段收起：只剩阶段头 + 尾栏，尾栏间距 = 收起头后 8 + 6，分叉恢复可点。
        val collapsed = buildChatListItems(
            listOf(assistant("a1", blocks, modelId = "deepseek-v4.1-flash", nativeAnchor = "anchor-a1")),
            overrideOf = { _, _ -> false },
        )
        assertEquals(listOf("m:a1#stage:r:1:0#header", "m:a1:footer"), keysOf(collapsed))
        assertEquals(listOf(20.dp, 14.dp), collapsed.items.map { it.topGap })
        assertEquals(ReplyBranchState.READY, (collapsed.items.last() as ChatFooterItem).branchState)
    }

    // ---------- 工具组 / 卡片 / 中断 ----------

    @Test fun interleavedReasoningAndToolsKeepOriginalOrder() {
        val blocks = listOf(toolBlock("c1"), reasoning("r:1:1"), toolBlock("c2"), text("t:1:2", "汇报"))
        val result = buildChatListItems(listOf(assistant("a1", blocks)), overrideOf = { _, _ -> true })
        assertEquals(
            // 阶段以首个工具块的 block.id 作为稳定 id："stage:tool:c1"
            listOf(
                "m:a1#stage:tool:c1#header",
                "m:a1#tools:c1", "m:a1#r:1:1", "m:a1#tools:c2", "m:a1#t:1:2", "m:a1:footer",
            ),
            keysOf(result),
        )
        assertEquals(listOf(20.dp, 6.dp, 0.dp, 4.dp, 0.dp, 6.dp), result.items.map { it.topGap })
        assertEquals(listOf("tools:c1", "r:1:1", "tools:c2"), result.items.filter {
            it is ChatStageReasoningItem || it is ChatStageToolGroupItem
        }.map { it.key.removePrefix("m:a1#") })
    }

    @Test fun viewedImageToolGroupUsesOwnContentType() {
        val blocks = listOf(toolBlock("c1", name = "read_image", imageIds = listOf("img-1")))
        val result = buildChatListItems(listOf(assistant("a1", blocks, nativeAnchor = "anchor-a1")))
        val group = result.items.filterIsInstance<ChatStageToolGroupItem>().single()
        assertTrue(group.viewedImages)
        assertEquals("stage-viewed-images", group.contentType)
        assertEquals("tools:c1", group.groupId)
        assertEquals(listOf("c1"), group.tools.map { it.id })
        // 只有工具过程块也算已有可见内容：完成后同样生成尾栏（正文为空，复制置灰）。
        assertEquals(listOf("m:a1#stage:tool:c1#header", "m:a1#tools:c1", "m:a1:footer"), keysOf(result))
        assertEquals(listOf(20.dp, 6.dp, 6.dp), result.items.map { it.topGap })
        val footer = result.items.last() as ChatFooterItem
        assertEquals("", footer.copyText)
        assertEquals(ReplyBranchState.READY, footer.branchState)
    }

    @Test fun cardsAreAlwaysEmittedNotCountedAndKeepOrderAndGaps() {
        val approval = approvalBlock()
        val error = errorBlock()
        val blocks = listOf(reasoning("r:1:0"), toolBlock("c1"), approval, text("t:1:1", "汇报"), error)
        // 默认收起（过程项 2 > 1）：过程块不生成 item，但审批/错误卡始终生成且不计入阶段计数。
        val collapsed = buildChatListItems(listOf(assistant("a1", blocks)))
        val header = collapsed.items.filterIsInstance<ChatStageHeaderItem>().single()
        assertFalse(header.expanded)
        assertEquals(1, header.reasoningCount)
        assertEquals(1, header.toolCount)
        assertTrue("卡片不计入过程项", !header.expanded)
        assertEquals(
            listOf("m:a1#stage:r:1:0#header", "m:a1#gate:g1", "m:a1#t:1:1", "m:a1#error:turn-1", "m:a1:footer"),
            keysOf(collapsed),
        )
        // 卡片 topGap：收起头后 8 + 卡片前 4 = 12；错误卡前 8；正文不随折叠消失
        assertEquals(listOf(20.dp, 12.dp, 0.dp, 8.dp, 6.dp), collapsed.items.map { it.topGap })
        val cards = collapsed.items.filterIsInstance<ChatStageCardItem>()
        assertEquals(listOf(approval, error), cards.map { it.block })
        assertEquals("stage-card", cards[0].contentType)
        assertTrue(collapsed.items.none { it is ChatStageReasoningItem || it is ChatStageToolGroupItem })

        // 展开后：思考(6) → 工具组(4) → 审批卡(0+4) → 汇报(0) → 错误卡(0+8) → 尾栏(6)
        val expanded = buildChatListItems(listOf(assistant("a1", blocks)), overrideOf = { _, _ -> true })
        assertEquals(
            listOf(
                "m:a1#stage:r:1:0#header", "m:a1#r:1:0", "m:a1#tools:c1", "m:a1#gate:g1",
                "m:a1#t:1:1", "m:a1#error:turn-1", "m:a1:footer",
            ),
            keysOf(expanded),
        )
        assertEquals(listOf(20.dp, 6.dp, 4.dp, 4.dp, 0.dp, 8.dp, 6.dp), expanded.items.map { it.topGap })
    }

    @Test fun legacyGatesAndErrorsAreAppendedToBlocksOnce() {
        val gate = SafetyGateState(id = "g1", toolCallId = "c1", toolName = "write", targetPath = "/a", reason = "写入", diff = null)
        val question = QuestionGateState(eventId = "q1", sessionId = "s", question = "选哪个？")
        val message = assistant("a1", listOf(reasoning("r:1:0")), error = "boom", safetyGate = gate, questionGate = question)
        val blocks = chatMessageBlocks(message)
        assertEquals(listOf("r:1:0", "gate:g1", "question:q1", "error:a1"), blocks.map { it.id })
        // 已显式包含在 blocks 里的错误块不重复追加
        val withError = assistant("a1", listOf(reasoning("r:1:0"), errorBlock("error:custom", "x")), error = "boom")
        assertEquals(listOf("r:1:0", "error:custom"), chatMessageBlocks(withError).map { it.id })
        // 没有任何 blocks 的旧记录走 legacy 迁移：思考 → 工具 → 正文
        val legacy = ChatMessage(
            id = "old1", role = MessageRole.ASSISTANT, content = "旧正文", thinking = "旧思考",
            toolCalls = listOf(ToolCallState(id = "c1", name = "bash", argumentsJson = "{}", status = ToolCallStatus.SUCCESS)),
        )
        assertEquals(listOf("legacy:reasoning:old1", "tool:c1", "legacy:text:old1"), chatMessageBlocks(legacy).map { it.id })
    }

    @Test fun leadingCardsAndTextOnlyStagesProduceNoFoldHeader() {
        val message = assistant("a1", listOf(questionBlock("q1"), text("t:1:1", "只有正文")))
        val result = buildChatListItems(listOf(message))
        assertTrue(result.items.none { it is ChatStageHeaderItem })
        assertEquals(listOf("m:a1#question:q1", "m:a1#t:1:1", "m:a1:footer"), keysOf(result))
        // 首项独立卡片：消息间距 20 + 卡片前 4；卡片之后紧跟正文不加阶段间距；尾栏 6dp
        assertEquals(listOf(24.dp, 0.dp, 6.dp), result.items.map { it.topGap })
    }

    @Test fun interruptedItemOnlyOnLastThreadMessage() {
        val message = assistant("a1", listOf(text("t:1:1", "部分回答")), interrupted = true)
        val messages = listOf(user("u1"), message)
        val hit = buildChatListItems(messages, lastThreadMessageId = message.id)
        assertEquals(
            listOf("m:u1", "m:a1#t:1:1", "m:a1:interrupted", "m:a1:footer"),
            keysOf(hit),
        )
        val interrupted = hit.items.filterIsInstance<ChatInterruptedItem>().single()
        assertEquals("m:a1:interrupted", interrupted.key)
        assertEquals(0.dp, interrupted.topGap)
        assertEquals(6.dp, hit.items.last().topGap)

        // 末尾消息已不是它（例如之后主机又追加了本地错误条）：不再显示“继续生成”，但仍保留“已中断”标记由气泡块自己承担
        val past = buildChatListItems(messages, lastThreadMessageId = "agent-error-1")
        assertEquals(listOf("m:u1", "m:a1#t:1:1", "m:a1:footer"), keysOf(past))
        assertTrue(past.items.none { it is ChatInterruptedItem })
    }

    // ---------- 交付 / 尾栏 ----------

    @Test fun deliveryItemOnlyForNonStreamingAssistantWithCandidates() {
        val blocks = listOf(toolBlock("c1", name = "write", targetPath = "out/report.md"), text("t:1:1", "报告已生成"))
        val done = buildChatListItems(listOf(assistant("a1", blocks)))
        // 阶段从首个工具块开始（"stage:tool:c1"），过程项只有 1 个 → 默认展开：阶段头 → 工具组 → 正文 → 交付 → 尾栏。
        assertEquals(
            listOf("m:a1#stage:tool:c1#header", "m:a1#tools:c1", "m:a1#t:1:1", "m:a1:delivery", "m:a1:footer"),
            keysOf(done),
        )
        assertEquals(listOf(20.dp, 6.dp, 0.dp, 0.dp, 6.dp), done.items.map { it.topGap })
        val delivery = done.items.filterIsInstance<ChatDeliveryItem>().single()
        assertEquals("m:a1:delivery", delivery.key)
        assertEquals("delivery", delivery.contentType)
        assertEquals(0.dp, delivery.topGap)
        assertEquals("报告已生成", delivery.message.content)

        // 流式期间不显示交付，但有可见内容就已经有尾栏（复制当前正文、分叉锁定到本轮结束）
        val streaming = buildChatListItems(listOf(assistant("a1", blocks, streaming = true)))
        assertTrue(streaming.items.none { it is ChatDeliveryItem })
        assertEquals(
            listOf("m:a1#stage:tool:c1#header", "m:a1#tools:c1", "m:a1#t:1:1", "m:a1:footer"),
            keysOf(streaming),
        )
        val streamingFooter = streaming.items.last() as ChatFooterItem
        assertEquals("报告已生成", streamingFooter.copyText)
        assertEquals(ReplyBranchState.WAITING_FOR_TURN_END, streamingFooter.branchState)

        // 没有交付候选（普通回答）→ 不生成空的交付 item
        val plain = buildChatListItems(listOf(assistant("a1", listOf(text("t:1:1", "普通回答，没有文件。")))))
        assertTrue(plain.items.none { it is ChatDeliveryItem })
    }

    @Test fun deliveryLookupIsUsedOnlyForNonStreamingMessages() {
        val queried = mutableListOf<String>()
        val lookup: (ChatMessage) -> Boolean = { message ->
            queried += message.id
            message.id == "a1"
        }
        // 列表侧传入带缓存的判定：非流式助手消息使用判定结果（即使正文里没有真实路径也按判定为准）
        val done = buildChatListItems(listOf(assistant("a1", listOf(text("t:1:1", "普通回答")))), deliveryLookup = lookup)
        assertTrue(done.items.any { it is ChatDeliveryItem })
        assertEquals(listOf("a1"), queried)
        // 流式消息不查询交付判定、不生成交付 item（避免每个增量都扫描路径）
        queried.clear()
        val streaming = buildChatListItems(
            listOf(assistant("a2", listOf(text("t:2:1", "流式中"))), assistant("a3", listOf(text("t:3:1", "流式中")), streaming = true)),
            deliveryLookup = lookup,
        )
        assertTrue(streaming.items.none { it is ChatDeliveryItem })
        assertEquals(listOf("a2"), queried)
        // 用户消息不查询交付判定
        queried.clear()
        buildChatListItems(listOf(user("u1")), deliveryLookup = lookup)
        assertTrue(queried.isEmpty())
    }

    @Test fun footerCarriesCopyTextAndBranchStateWithStableGaps() {
        val message = assistant(
            "a1", listOf(reasoning("r:1:0"), toolBlock("c1"), text("t:1:1", "最终答案")),
            modelId = "[\"deskone-gateway\",\"claude-sonnet-4\"]", inputTokens = 10, outputTokens = 20,
            nativeAnchor = "anchor-a1",
        )
        val result = buildChatListItems(listOf(message))
        val footer = result.items.last() as ChatFooterItem
        assertEquals("m:a1:footer", footer.key)
        assertEquals("footer", footer.contentType)
        assertEquals("最终答案", footer.copyText)
        assertEquals(ReplyBranchState.READY, footer.branchState)
        assertEquals(ChatItemSpacing.Footer, footer.topGap)

        // 只有元信息、没有可见内容：不生成任何 item（不再有 meta-only 尾栏）
        assertTrue(buildChatListItems(listOf(assistant("a1", emptyList(), outputTokens = 5))).items.isEmpty())
        // 有原生锚点但暂时没有正文：尾栏照样生成，复制置灰（copyText 为空）、可分叉，间距为消息间距 + 6
        val anchorOnly = buildChatListItems(listOf(assistant("a1", emptyList(), nativeAnchor = "anchor-1"))).items.single() as ChatFooterItem
        assertNotNull(anchorOnly)
        assertEquals("m:a1:footer", anchorOnly.key)
        assertEquals("", anchorOnly.copyText)
        assertEquals(ReplyBranchState.READY, anchorOnly.branchState)
        assertEquals(ChatItemSpacing.Message + ChatItemSpacing.Footer, anchorOnly.topGap)
    }

    @Test fun streamingFooterTracksCurrentCopyTextAndUnlocksBranchOnlyAfterTurnEnds() {
        // 正文流式增长：尾栏 key 稳定、copyText 跟随当前已输出正文，分叉在运行中始终锁定。
        val first = buildChatListItems(listOf(user("u1"), assistant("a1", listOf(reasoning("r:1:0"), text("t:1:1", "正在输")), streaming = true, nativeAnchor = "anchor-a1")))
        val firstFooter = first.items.last() as ChatFooterItem
        assertEquals("m:a1:footer", firstFooter.key)
        assertEquals("正在输", firstFooter.copyText)
        assertEquals(ReplyBranchState.READY, firstFooter.branchState)

        val grown = buildChatListItems(listOf(user("u1"), assistant("a1", listOf(reasoning("r:1:0"), text("t:1:1", "正在输出更多内容")), streaming = true, nativeAnchor = "anchor-a1")))
        val grownFooter = grown.items.last() as ChatFooterItem
        assertEquals("m:a1:footer", grownFooter.key)
        assertEquals("正在输出更多内容", grownFooter.copyText)
        assertEquals(ReplyBranchState.READY, grownFooter.branchState)

        // 同一消息流式结束：尾栏原位保留，分叉恢复可点，复制仍是完整正文。
        val done = buildChatListItems(listOf(user("u1"), assistant("a1", listOf(reasoning("r:1:0"), text("t:1:1", "正在输出更多内容")), streaming = false, nativeAnchor = "anchor-a1")))
        val doneFooter = done.items.last() as ChatFooterItem
        assertEquals("m:a1:footer", doneFooter.key)
        assertEquals("正在输出更多内容", doneFooter.copyText)
        assertEquals(ReplyBranchState.READY, doneFooter.branchState)
        assertEquals(firstFooter.topGap, doneFooter.topGap)

        // 整轮仍在运行（threadRunning=true）：即使该助手消息自身已非 streaming（工具间隙里的中间消息），分叉仍不可点。
        val gapBlocks = listOf(text("t:1:1", "中间汇报"))
        val duringTurn = buildChatListItems(
            listOf(user("u1"), assistant("a1", gapBlocks, nativeAnchor = "anchor-a1")),
            threadRunning = true,
        ).items.last() as ChatFooterItem
        assertEquals(ReplyBranchState.READY, duringTurn.branchState)
        assertEquals("中间汇报", duringTurn.copyText)
        val afterTurn = buildChatListItems(
            listOf(user("u1"), assistant("a1", gapBlocks, nativeAnchor = "anchor-a1")),
            threadRunning = false,
        ).items.last() as ChatFooterItem
        assertEquals(ReplyBranchState.READY, afterTurn.branchState)
        // 已完成正文但没有后端锚点：尾栏仍可复制，分叉明确不可用而不是点了才报错。
        val noAnchor = buildChatListItems(listOf(user("u1"), assistant("a1", gapBlocks))).items.last() as ChatFooterItem
        assertEquals("中间汇报", noAnchor.copyText)
        assertEquals(ReplyBranchState.UNAVAILABLE, noAnchor.branchState)
    }

    @Test fun pseudoAssistantMessagesNeverGetReplyActionFooter() {
        // 本地错误条、主机通知、提问占位仍以助手角色渲染各自的卡片/提示，但不是“回复”，不能出现复制分叉尾栏。
        val localError = ChatMessage(id = "agent-error-1", role = MessageRole.ASSISTANT, error = "连接失败")
        val notice = ChatMessage(id = "n7", role = MessageRole.ASSISTANT, content = "会话已结束", createdAt = 0L)
        val question = ChatMessage(
            id = "question-q1",
            role = MessageRole.ASSISTANT,
            questionGate = QuestionGateState(eventId = "q1", sessionId = "s1", question = "选哪个？"),
        )
        val result = buildChatListItems(listOf(user("u1"), localError, notice, question))
        assertTrue("伪助手消息不生成回复尾栏", result.items.none { it is ChatFooterItem })
        // 内容本身照常显示：错误卡、通知正文、提问卡都不因排除尾栏而消失。
        assertTrue(result.items.any { it is ChatStageCardItem && it.block is ErrorBlock })
        assertTrue(result.items.any { it is ChatStageReportItem && it.block.text == "会话已结束" })
        assertTrue(result.items.any { it is ChatStageCardItem && it.block is QuestionBlock })
    }

    // ---------- 浏览器截图 ----------

    @Test fun capturesAttachOnlyToCurrentAssistantMessageAsLastContent() {
        val c1 = capture("cap-1", "t1", createdAt = 1000L)
        val c2 = capture("cap-2", "t1", createdAt = 2000L, region = ScreenshotRegion(10, 20, 320, 200))
        val messages = listOf(
            user("u1"), assistant("a1", listOf(text("t:1:1", "第一轮回答"))),
            user("u2"), assistant("a2", listOf(reasoning("r:2:0"), text("t:2:1", "第二轮回答")), streaming = true),
        )
        val result = buildChatListItems(messages, captures = listOf(c1, c2))
        val captureItems = result.items.filterIsInstance<ChatBrowserCapturesItem>()
        assertEquals(1, captureItems.size)
        val item = captureItems.single()
        assertEquals("a2", item.messageId)
        assertEquals("m:a2:captures", item.key)
        assertEquals("browser-captures", item.contentType)
        assertEquals(listOf(c1, c2), item.captures)
        // 流式进行中挂在当前助手消息内容末尾、尾栏之前；尾栏已提前出现且分叉锁定
        assertEquals("m:a2:captures", result.items[result.items.lastIndex - 1].key)
        val footer = result.items.last() as ChatFooterItem
        assertEquals("m:a2:footer", footer.key)
        assertEquals("第二轮回答", footer.copyText)
        assertEquals(ReplyBranchState.WAITING_FOR_TURN_END, footer.branchState)
        // 汇报正文之后留 10dp 间距
        assertEquals(ChatItemSpacing.BeforeCaptures, item.topGap)
        // 上一轮助手消息不挂截图
        assertTrue(result.items.none { it.key == "m:a1:captures" })
    }

    @Test fun capturesSitBetweenDeliveryAndFooterWhenCompleted() {
        val cap = capture("cap-1", "t1")
        val blocks = listOf(toolBlock("c1", name = "write", targetPath = "out/report.md"), text("t:1:1", "已生成报告"))
        val result = buildChatListItems(listOf(assistant("a1", blocks, modelId = "m1")), captures = listOf(cap))
        val keys = keysOf(result)
        val deliveryIndex = keys.indexOf("m:a1:delivery")
        val captureIndex = keys.indexOf("m:a1:captures")
        val footerIndex = keys.indexOf("m:a1:footer")
        assertTrue(deliveryIndex in 0 until captureIndex)
        assertTrue(captureIndex < footerIndex)
        assertEquals(ChatItemSpacing.BeforeCaptures, result.items[captureIndex].topGap)
        assertEquals(ChatItemSpacing.Footer, result.items[footerIndex].topGap)
    }

    @Test fun capturesWithoutAssistantMessageProduceNoItem() {
        val cap = capture("cap-1", "t1")
        val result = buildChatListItems(listOf(user("u1")), captures = listOf(cap))
        assertTrue(result.items.none { it is ChatBrowserCapturesItem })
        // 没有截图时不生成截图 item
        val none = buildChatListItems(listOf(user("u1"), assistant("a1", listOf(text("t:1:1", "答")))), captures = emptyList())
        assertTrue(none.items.none { it is ChatBrowserCapturesItem })
    }

    @Test fun capturesFilteredByThreadAndDeduplicatedPreservingOrder() {
        val a1 = capture("cap-1", "thread-a")
        val b1 = capture("cap-2", "thread-b")
        val a2 = capture("cap-3", "thread-a")
        val mixed = listOf(a1, b1, a1, a2, a2)
        assertEquals(listOf(a1, a2), browserCapturesForThread(mixed, "thread-a"))
        assertEquals(listOf(b1), browserCapturesForThread(mixed, "thread-b"))
        assertEquals(emptyList<BrowserCapture>(), browserCapturesForThread(mixed, "thread-c"))
        assertTrue(browserCapturesForThread(null, "thread-a").isEmpty())
    }

    @Test fun captureCaptionShowsClockAndWholeOrRegionArea() {
        val zone = ZoneId.of("Asia/Shanghai")
        val time = Instant.parse("2026-01-02T03:04:00Z").toEpochMilli()
        assertEquals("11:04 · 整页 1280×800", browserCaptureCaption(capture("c1", "t", createdAt = time), zone))
        assertEquals(
            "11:04 · 局部 320×200",
            browserCaptureCaption(capture("c2", "t", createdAt = time, region = ScreenshotRegion(10, 20, 320, 200)), zone),
        )
        // 没有时间记录时不显示时钟部分
        assertEquals("整页 1280×800", browserCaptureCaption(capture("c3", "t", createdAt = 0L), zone))
        assertEquals(
            "局部 320×200",
            browserCaptureCaption(capture("c4", "t", createdAt = 0L, region = ScreenshotRegion(0, 0, 320, 200)), zone),
        )
    }

    // ---------- 分页条、索引映射与滚动恢复 ----------

    @Test fun historyHeaderIsPrependedAndKeepsMessageGap() {
        val withBar = buildChatListItems(listOf(user("u1")), historyBar = HistoryBarUi.LoadMore)
        val header = withBar.items.first() as ChatHistoryHeaderItem
        assertEquals("history:header", header.key)
        assertEquals("history-header", header.contentType)
        assertEquals(0.dp, header.topGap)
        assertNull(header.messageId)
        assertEquals(HistoryBarUi.LoadMore, header.ui)
        assertEquals("m:u1", withBar.items[1].key)
        assertEquals(ChatItemSpacing.Message, withBar.items[1].topGap)

        val withoutBar = buildChatListItems(listOf(user("u1")), historyBar = null)
        assertEquals(listOf("m:u1"), keysOf(withoutBar))
    }

    @Test fun historyBarUiMapsPaginationStates() {
        assertNull(historyBarUi(null))
        assertEquals(HistoryBarUi.LoadMore, historyBarUi(ThreadHistoryState(hasMore = true, cursor = 42L)))
        assertEquals(HistoryBarUi.Loading, historyBarUi(ThreadHistoryState(hasMore = true, loading = true)))
        // 正在加载优先于旧错误
        assertEquals(HistoryBarUi.Loading, historyBarUi(ThreadHistoryState(hasMore = true, loading = true, error = "x")))
        assertEquals(
            HistoryBarUi.Error(message = "网络断开", canRetry = true),
            historyBarUi(ThreadHistoryState(hasMore = true, error = "网络断开")),
        )
        assertEquals(
            HistoryBarUi.Error(message = "没有游标", canRetry = false),
            historyBarUi(ThreadHistoryState(hasMore = false, error = "没有游标")),
        )
        // 到顶（没有更多）时顶部条隐藏，短会话/无更早历史时不占一行。
        assertNull(historyBarUi(ThreadHistoryState(hasMore = false)))
    }

    @Test fun messageFirstItemIndexMappingAccountsForHeaderAndSplitItems() {
        val result = buildChatListItems(
            messages = listOf(user("u1"), assistant("a1", twoStageBlocks())),
            historyBar = HistoryBarUi.NoMore,
        )
        val mapping = chatMessageFirstItemIndices(result.items)
        // item 0 是分页条；消息下标 0/1 对应 item 下标 1/2，不能把消息下标直接当 item 下标。
        assertEquals("history:header", result.items[0].key)
        assertEquals(1, mapping["u1"])
        assertEquals(2, mapping["a1"])
        assertEquals("m:a1#stage:r:1:0#header", result.items[mapping.getValue("a1")].key)
        assertNull(mapping["history:header"])

        // 折叠 / 展开改变后续 item 数，映射跟着新列表重新计算
        val expanded = buildChatListItems(
            messages = listOf(user("u1"), assistant("a1", twoStageBlocks())),
            historyBar = HistoryBarUi.NoMore,
            overrideOf = { _, _ -> true },
        )
        val expandedMapping = chatMessageFirstItemIndices(expanded.items)
        assertEquals(1, expandedMapping["u1"])
        assertEquals(2, expandedMapping["a1"])
        assertTrue(expanded.items.size > result.items.size)
        // 消息首 item 映射只取首次出现（即使同一消息含多个阶段 / 多个块）
        assertEquals(1, expandedMapping.values.count { it == 2 })
    }

    @Test fun messageItemKeyRecognitionAndKeyUniqueness() {
        val result = buildChatListItems(
            messages = listOf(user("u1"), assistant("a1", twoStageBlocks()), user("u2")),
            historyBar = HistoryBarUi.LoadMore,
            overrideOf = { _, _ -> true },
        )
        val keys = keysOf(result)
        assertEquals(keys.size, keys.toSet().size)
        assertFalse(ChatItemKeys.isMessageItemKey("history:header"))
        assertFalse(ChatItemKeys.isMessageItemKey(null))
        assertFalse(ChatItemKeys.isMessageItemKey(42))
        assertTrue(result.items.drop(1).all { ChatItemKeys.isMessageItemKey(it.key) })
        assertTrue(result.items.all { it.key == "history:header" || it.key.startsWith("m:") })
    }

    @Test fun resolveScrollRestoreIndexFollowsStableKeyAndFallsBackClamped() {
        val result = buildChatListItems(
            messages = listOf(user("u1"), assistant("a1", twoStageBlocks())),
            overrideOf = { _, _ -> true },
        )
        val items = result.items
        val reportKey = "m:a1#t:1:1"
        val reportIndex = items.indexOfFirst { it.key == reportKey }
        assertTrue(reportIndex > 0)
        // key 仍存在：以 key 的当前下标为准，忽略已过期的旧下标
        assertEquals(reportIndex, resolveScrollRestoreIndex(reportKey, savedIndex = 0, items = items))
        assertEquals(reportIndex, resolveScrollRestoreIndex(reportKey, savedIndex = 999, items = items))
        // key 已不存在（如该块被收起/移除）：回退旧下标并夹在有效范围内
        assertEquals(1, resolveScrollRestoreIndex("m:a1#r:1:0", 1, items.take(2)))
        assertEquals(items.lastIndex, resolveScrollRestoreIndex("m:gone:footer", 999, items))
        assertEquals(0, resolveScrollRestoreIndex("m:gone:footer", -3, items))
        // 没有保存 key 时直接沿用旧下标（仍夹在有效范围内）
        assertEquals(4, resolveScrollRestoreIndex(null, 4, items))
        assertEquals(0, resolveScrollRestoreIndex("anything", 5, emptyList()))
    }

    @Test fun assistantPrimingKeysCoverGalleryAndEveryStageUnitOnce() {
        val msg = assistant("a1", listOf(reasoning("r:1:0"), toolBlock("c1"), text("t:1:1", "汇报"), reasoning("r:1:2"), text("t:1:3", "再汇报")))
        val keys = assistantPrimingKeys(msg)
        assertEquals(
            listOf(
                "gallery",
                "stage:r:1:0#header", "r:1:0", "tools:c1", "t:1:1",
                "stage:r:1:2#header", "r:1:2", "t:1:3",
            ),
            keys,
        )
        assertEquals(keys.size, keys.toSet().size)
        // 纯正文消息：看图组 key + 正文 key
        assertEquals(listOf("gallery", "t:9:0"), assistantPrimingKeys(assistant("a2", listOf(text("t:9:0", "只有回答")))))
    }

    @Test fun 追加工具与更新状态均不重播工具组入场() {
        val first = toolBlock("one").tool
        val second = toolBlock("two").tool
        val item = ChatStageToolGroupItem("msg", "tools:one", listOf(first), false, null, androidx.compose.ui.unit.Dp(0f))
        assertEquals("tools:one", item.motionKey)
        assertEquals(item.motionKey, item.copy(tools = listOf(first.copy(durationMs = 4200L))).motionKey)
        assertEquals(item.motionKey, item.copy(tools = listOf(first, second)).motionKey)
        val restored = restoredMotionKeys(assistant("msg", listOf(toolBlock("one"), toolBlock("two"))))
        assertTrue("tools:two" in restored)
        assertTrue(ChatItemKeys.footer("msg") in restored)
    }
}
