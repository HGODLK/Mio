package com.deskone.ui.chat

import com.deskone.core.model.ApprovalBlock
import com.deskone.core.model.ErrorBlock
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.QuestionBlock
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对话阶段纯逻辑测试：阶段切分、本阶段计数、稳定阶段 key、独立折叠规则与用户消息加载状态。
 * 覆盖“每个阶段汇报各自带折叠组、计数只数本阶段、状态按稳定阶段 id 隔离”的约束。
 */
class ChatStagesTest {

    // ---------- 测试数据 ----------

    private fun reasoning(id: String, text: String = "思考", running: Boolean = false) =
        ReasoningBlock(id = id, text = text, running = running)

    private fun text(id: String, text: String = "正文") = TextBlock(id = id, text = text)

    private fun toolBlock(
        id: String,
        name: String = "bash",
        status: ToolCallStatus = ToolCallStatus.SUCCESS,
        imageIds: List<String> = emptyList(),
    ) = ToolCallBlock(
        id = "tool:$id",
        tool = ToolCallState(id = id, name = name, argumentsJson = "{}", status = status, imageIds = imageIds),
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

    // ---------- 阶段切分与计数 ----------

    @Test fun turnWithTwoProcessStagesSplitsByReportTextAndCountsOnlyOwnBlocks() {
        val stages = buildChatStages(
            listOf(
                reasoning("r:1:0"),
                toolBlock("c1"), toolBlock("c2"),
                text("t:1:1", "第一段汇报"),
                reasoning("r:1:2"),
                toolBlock("c3"),
                text("t:1:3", "第二段汇报"),
            ),
        )
        assertEquals(2, stages.size)

        val first = stages[0]
        assertEquals("stage:r:1:0", first.id)
        assertEquals(1, first.reasoningCount)
        assertEquals(2, first.toolCount)
        assertEquals(3, first.processItemCount)
        assertTrue(first.hasProcess)
        assertFalse(first.isLive)
        assertEquals(listOf("r:1:0", "tools:c1", "t:1:1"), first.units.map { it.key })
        assertEquals("第一段汇报", (first.units.last() as ChatStageUnit.Report).block.text)

        val second = stages[1]
        assertEquals("stage:r:1:2", second.id)
        assertEquals(1, second.reasoningCount)
        assertEquals(1, second.toolCount)
        assertEquals(2, second.processItemCount)
        assertEquals(listOf("r:1:2", "tools:c3", "t:1:3"), second.units.map { it.key })
        assertEquals("第二段汇报", (second.units.last() as ChatStageUnit.Report).block.text)

        // 两个阶段 id 不同：折叠状态互不影响
        assertNotEquals(first.id, second.id)
        assertNotEquals(first.headerKey, second.headerKey)
    }

    @Test fun trailingProcessOnlyBlocksFormALiveStage() {
        val stages = buildChatStages(
            listOf(
                reasoning("r:2:0"), toolBlock("c1"), text("t:2:1", "阶段汇报"),
                reasoning("r:2:2", running = true), toolBlock("c2", status = ToolCallStatus.RUNNING),
            ),
        )
        assertEquals(2, stages.size)
        assertFalse(stages[0].isLive)

        val running = stages[1]
        assertEquals("stage:r:2:2", running.id)
        assertTrue(running.hasProcess)
        assertTrue(running.isLive)
        assertFalse(running.units.any { it is ChatStageUnit.Report })
        assertEquals(listOf("r:2:2", "tools:c2"), running.units.map { it.key })
        assertEquals(1, running.reasoningCount)
        assertEquals(1, running.toolCount)
    }

    @Test fun runningToolAloneMakesStageLive() {
        val stage = buildChatStages(listOf(toolBlock("c1", status = ToolCallStatus.RUNNING))).single()
        assertTrue(stage.isLive)
        assertEquals(1, stage.toolCount)
        assertEquals(0, stage.reasoningCount)
    }

    @Test fun consecutiveReportTextsStayInTheSameStage() {
        val stages = buildChatStages(
            listOf(
                reasoning("r:3:0"),
                text("t:3:1", "汇报一"),
                text("t:3:2", "汇报二"),
                toolBlock("c1"),
                text("t:3:3", "下一阶段汇报"),
            ),
        )
        assertEquals(2, stages.size)
        assertEquals(listOf("r:3:0", "t:3:1", "t:3:2"), stages[0].units.map { it.key })
        assertEquals(0, stages[0].toolCount)
        // 第二阶段以工具块开头，id 取首个块的稳定 id
        assertEquals("stage:tool:c1", stages[1].id)
        assertEquals(listOf("tools:c1", "t:3:3"), stages[1].units.map { it.key })
        assertEquals(1, stages[1].toolCount)
    }

    @Test fun leadingTextBeforeProcessIsItsOwnStageWithoutFoldHeader() {
        val stages = buildChatStages(
            listOf(
                text("t:4:0", "开场白"),
                reasoning("r:4:1"),
                toolBlock("c1"),
                text("t:4:2", "最终汇报"),
            ),
        )
        assertEquals(2, stages.size)

        val intro = stages[0]
        assertEquals("stage:t:4:0", intro.id)
        assertFalse(intro.hasProcess)
        assertEquals(0, intro.processItemCount)
        assertEquals(listOf("t:4:0"), intro.units.map { it.key })
        assertEquals(listOf("t:4:0"), intro.entranceKeys)

        val work = stages[1]
        assertEquals("stage:r:4:1", work.id)
        assertTrue(work.hasProcess)
        assertEquals(1, work.reasoningCount)
        assertEquals(1, work.toolCount)
        assertEquals(listOf("r:4:1", "tools:c1", "t:4:2"), work.units.map { it.key })
    }

    @Test fun textOnlyAndEmptyInputs() {
        assertTrue(buildChatStages(emptyList()).isEmpty())
        // 纯空白正文不产生可见内容，也不单独成段
        assertTrue(buildChatStages(listOf(text("t:5:0", "   "), text("t:5:1", "\n"))).isEmpty())

        val single = buildChatStages(listOf(text("t:5:2", "只有一个回答"))).single()
        assertEquals("stage:t:5:2", single.id)
        assertFalse(single.hasProcess)
        assertEquals(0, single.processItemCount)
        assertEquals(listOf("t:5:2"), single.units.map { it.key })
        assertFalse(single.entranceKeys.contains(single.headerKey))

        val merged = buildChatStages(listOf(text("t:5:3", "a"), text("t:5:4", "b"))).single()
        assertEquals(listOf("t:5:3", "t:5:4"), merged.units.map { it.key })
    }

    @Test fun blankTextDoesNotSplitAProcessRun() {
        val stages = buildChatStages(listOf(toolBlock("c1"), text("t:6:0", "  "), toolBlock("c2")))
        assertEquals(1, stages.size)
        assertEquals(2, stages.single().toolCount)
        assertEquals(listOf("tools:c1", "tools:c2"), stages.single().units.map { it.key })
    }

    // ---------- 工具分组与稳定 key ----------

    @Test fun toolGroupsSplitByViewedImagesReasoningAndKeepFirstToolKey() {
        val stages = buildChatStages(
            listOf(
                toolBlock("c1"), toolBlock("c2"),
                toolBlock("c3", name = "read_image", imageIds = listOf("img-1")),
                toolBlock("c4", name = "read_image", imageIds = listOf("img-2")),
                toolBlock("c5"),
                reasoning("r:7:0"),
                toolBlock("c6"),
            ),
        )
        val stage = stages.single()
        assertEquals(6, stage.toolCount)
        assertEquals(1, stage.reasoningCount)
        assertEquals(
            listOf("tools:c1", "tools:c3", "tools:c5", "r:7:0", "tools:c6"),
            stage.units.map { it.key },
        )
        val groups = stage.units.filterIsInstance<ChatStageUnit.ToolGroup>()
        assertEquals(listOf(listOf("c1", "c2"), listOf("c3", "c4"), listOf("c5"), listOf("c6")), groups.map { group -> group.tools.map { it.id } })
        assertEquals(listOf(false, true, false, false), groups.map { it.viewedImages })
    }

    @Test fun appendingToolsKeepsGroupKeySoEntranceDoesNotReplay() {
        val before = buildChatStages(listOf(toolBlock("c1"))).single()
        val after = buildChatStages(listOf(toolBlock("c1"), toolBlock("c2"))).single()
        assertEquals("tools:c1", before.units.single().key)
        assertEquals("tools:c1", after.units.single().key)
        assertEquals(listOf("tools:c1"), before.units.map { it.key })
        assertEquals(listOf("tools:c1"), after.units.map { it.key })
        assertEquals(listOf("c1"), (before.units.single() as ChatStageUnit.ToolGroup).tools.map { it.id })
        assertEquals(listOf("c1", "c2"), (after.units.single() as ChatStageUnit.ToolGroup).tools.map { it.id })
        assertEquals(1, before.toolCount)
        assertEquals(2, after.toolCount)
    }

    @Test fun stageIdAndHeaderKeyStayStableWhileStreamingGrows() {
        var blocks: List<MessageContentBlock> = listOf(reasoning("r:10:0"))
        var stages = buildChatStages(blocks)
        assertEquals(listOf("stage:r:10:0"), stages.map { it.id })
        val firstId = stages[0].id
        val firstHeaderKey = stages[0].headerKey
        assertEquals("stage:r:10:0#header", firstHeaderKey)
        assertNotEquals(firstId, firstHeaderKey)

        // 追加工具：仍是同一阶段、同一 id / 头 key，计数增长但阶段不换
        blocks = blocks + toolBlock("c1")
        stages = buildChatStages(blocks)
        assertEquals(listOf("stage:r:10:0"), stages.map { it.id })
        assertEquals(firstHeaderKey, stages[0].headerKey)
        assertEquals(1, stages[0].toolCount)

        // 追加汇报正文：仍是同一阶段
        blocks = blocks + text("t:10:1", "阶段汇报")
        stages = buildChatStages(blocks)
        assertEquals(listOf("stage:r:10:0"), stages.map { it.id })
        assertEquals(firstHeaderKey, stages[0].headerKey)
        assertEquals(1, stages[0].toolCount)
        assertEquals(listOf("r:10:0", "tools:c1", "t:10:1"), stages[0].units.map { it.key })

        // 汇报之后又出现过程块：开下一阶段，旧阶段 id / 计数 / 内容完全不变
        blocks = blocks + reasoning("r:10:2", running = true)
        stages = buildChatStages(blocks)
        assertEquals(listOf("stage:r:10:0", "stage:r:10:2"), stages.map { it.id })
        assertEquals(firstId, stages[0].id)
        assertEquals(firstHeaderKey, stages[0].headerKey)
        assertEquals("stage:r:10:2#header", stages[1].headerKey)
        assertNotEquals(stages[0].headerKey, stages[1].headerKey)
        assertEquals(1, stages[0].reasoningCount)
        assertEquals(1, stages[0].toolCount)
        assertEquals(listOf("r:10:0", "tools:c1", "t:10:1"), stages[0].units.map { it.key })
        assertEquals(0, stages[1].toolCount)
        assertTrue(stages[1].isLive)

        // 新阶段继续追加工具和汇报，不影响第一阶段
        blocks = blocks + toolBlock("c2") + text("t:10:3", "第二阶段汇报")
        stages = buildChatStages(blocks)
        assertEquals(listOf("stage:r:10:0", "stage:r:10:2"), stages.map { it.id })
        assertEquals(1, stages[0].toolCount)
        assertEquals(1, stages[1].toolCount)
        assertEquals(listOf("r:10:2", "tools:c2", "t:10:3"), stages[1].units.map { it.key })
    }

    @Test fun entranceKeysCoverHeaderAndEveryUnitExactlyOnce() {
        val stages = buildChatStages(
            listOf(
                reasoning("r:11:0"), toolBlock("c1"), text("t:11:1", "汇报"),
                reasoning("r:11:2"), text("t:11:3", "再汇报"),
            ),
        )
        val keys = stages.flatMap { it.entranceKeys }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(
            listOf(
                "stage:r:11:0#header", "r:11:0", "tools:c1", "t:11:1",
                "stage:r:11:2#header", "r:11:2", "t:11:3",
            ),
            keys,
        )
        // 阶段 id 本身不参与入场登记，只有阶段头 key 和块 key
        assertFalse(keys.contains("stage:r:11:0"))
    }

    // ---------- 审批 / 提问 / 错误卡独立 ----------

    @Test fun cardsStayInPlaceAndAreNotCountedOrFolded() {
        val approval = approvalBlock()
        val question = questionBlock()
        val error = errorBlock()
        val stage = buildChatStages(
            listOf(
                reasoning("r:12:0"), toolBlock("c1"), approval,
                text("t:12:1", "汇报"), question, error,
            ),
        ).single()
        assertEquals(1, stage.reasoningCount)
        assertEquals(1, stage.toolCount)
        assertTrue(stage.hasProcess)
        assertFalse(stage.hasToolAttention)
        assertEquals(listOf("r:12:0", "tools:c1", "gate:g1", "t:12:1", "question:q1", "error:turn-1"), stage.units.map { it.key })
        val cards = stage.units.filterIsInstance<ChatStageUnit.Card>()
        assertEquals(listOf(approval, question, error), cards.map { it.block })
    }

    @Test fun cardsDoNotSplitAProcessStage() {
        val approval = approvalBlock()
        val tool = toolBlock("c1")
        val stages = buildChatStages(listOf(tool, approval, toolBlock("c2"), text("t:13:1", "汇报")))
        val stage = stages.single()
        assertEquals(2, stage.toolCount)
        assertEquals(listOf("tools:c1", "gate:g1", "tools:c2", "t:13:1"), stage.units.map { it.key })
    }

    @Test fun leadingCardOrErrorOnlyMessageIsItsOwnStageWithoutProcessHeader() {
        val stages = buildChatStages(listOf(approvalBlock(), reasoning("r:14:0"), text("t:14:1", "汇报")))
        assertEquals(2, stages.size)
        assertEquals(listOf("gate:g1"), stages[0].units.map { it.key })
        assertFalse(stages[0].hasProcess)
        assertEquals("stage:r:14:0", stages[1].id)
        assertEquals(listOf("r:14:0", "t:14:1"), stages[1].units.map { it.key })

        val errorOnly = buildChatStages(listOf(errorBlock())).single()
        assertFalse(errorOnly.hasProcess)
        assertEquals(0, errorOnly.processItemCount)
        assertEquals(listOf("error:turn-1"), errorOnly.units.map { it.key })
        // 无过程阶段没有阶段头 key，只有卡片自身（卡片不参与入场动画，登记后也不会被查询）
        assertEquals(listOf("error:turn-1"), errorOnly.entranceKeys)
    }

    // ---------- 折叠默认规则：按阶段独立判定 ----------

    @Test fun singleProcessItemStageIsExpandedByDefault() {
        val singleReasoning = buildChatStages(listOf(reasoning("r:20:0"), text("t:20:1", "汇报"))).single()
        assertEquals(1, singleReasoning.processItemCount)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = singleReasoning, interrupted = false))

        val singleTool = buildChatStages(listOf(toolBlock("c1"), text("t:20:2", "汇报"))).single()
        assertEquals(1, singleTool.processItemCount)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = singleTool, interrupted = false))
    }

    @Test fun completedMultiItemStageIsCollapsedByDefault() {
        val reasoningAndTool = buildChatStages(listOf(reasoning("r:21:0"), toolBlock("c1"), text("t:21:1", "汇报"))).single()
        assertEquals(2, reasoningAndTool.processItemCount)
        assertFalse(resolveStageExpanded(override = null, everLive = false, stage = reasoningAndTool, interrupted = false))

        val twoTools = buildChatStages(listOf(toolBlock("c1"), toolBlock("c2"), text("t:21:2", "汇报"))).single()
        assertEquals(2, twoTools.processItemCount)
        assertFalse(resolveStageExpanded(override = null, everLive = false, stage = twoTools, interrupted = false))
    }

    @Test fun stageThatWasLiveStaysExpandedAfterCompletion() {
        val completed = buildChatStages(listOf(reasoning("r:22:0"), toolBlock("c1"), text("t:22:1", "汇报"))).single()
        assertFalse(resolveStageExpanded(override = null, everLive = false, stage = completed, interrupted = false))
        // 运行中曾自动展开过：完成瞬间保持展开，不收起高度、不闪跳
        assertTrue(resolveStageExpanded(override = null, everLive = true, stage = completed, interrupted = false))
    }

    @Test fun userOverrideAlwaysWins() {
        val collapsedStage = buildChatStages(listOf(reasoning("r:23:0"), toolBlock("c1"), text("t:23:1", "汇报"))).single()
        assertTrue(resolveStageExpanded(override = true, everLive = false, stage = collapsedStage, interrupted = false))
        // 用户手动收起后，即使运行中 / 曾运行过 / 中断，也尊重用户选择
        assertFalse(resolveStageExpanded(override = false, everLive = true, stage = collapsedStage, interrupted = true))
    }

    @Test fun eachStageResolvesIndependently() {
        val stages = buildChatStages(
            listOf(
                reasoning("r:24:0"), toolBlock("c1"), text("t:24:1", "第一阶段汇报"),
                reasoning("r:24:2"), toolBlock("c2"), text("t:24:3", "第二阶段汇报"),
            ),
        )
        assertEquals(2, stages.size)
        // 第二阶段仍在运行：只有它默认展开；第一阶段已完成且过程项为 2，默认收起
        assertFalse(resolveStageExpanded(override = null, everLive = false, stage = stages[0], interrupted = false))
        assertTrue(resolveStageExpanded(override = null, everLive = true, stage = stages[1], interrupted = false))
        // 只收起第二阶段不影响第一阶段
        val overrides = mapOf(stages[1].id to false)
        assertFalse(resolveStageExpanded(override = overrides[stages[1].id], everLive = true, stage = stages[1], interrupted = false))
        assertFalse(resolveStageExpanded(override = overrides[stages[0].id], everLive = false, stage = stages[0], interrupted = false))
    }

    @Test fun interruptedTurnExpandsCompletedStages() {
        val completed = buildChatStages(listOf(reasoning("r:25:0"), toolBlock("c1"), text("t:25:1", "汇报"))).single()
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = completed, interrupted = true))
    }

    @Test fun waitingOrFailedToolExpandsStageOthersStayCollapsed() {
        val waiting = buildChatStages(
            listOf(reasoning("r:26:0"), toolBlock("c1", status = ToolCallStatus.WAITING_APPROVAL)),
        ).single()
        assertTrue(waiting.hasToolAttention)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = waiting, interrupted = false))

        val failed = buildChatStages(
            listOf(reasoning("r:26:1"), toolBlock("c1", status = ToolCallStatus.FAILED)),
        ).single()
        assertTrue(failed.hasToolAttention)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = failed, interrupted = false))

        val denied = buildChatStages(
            listOf(reasoning("r:26:2"), toolBlock("c1", status = ToolCallStatus.DENIED)),
        ).single()
        assertFalse(denied.hasToolAttention)
        assertFalse(resolveStageExpanded(override = null, everLive = false, stage = denied, interrupted = false))
    }

    @Test fun subagentAndViewedImageStagesExpandByDefault() {
        val subagent = buildChatStages(
            listOf(reasoning("r:27:0"), toolBlock("c1"), toolBlock("c2", name = "subagent")),
        ).single()
        assertEquals(3, subagent.processItemCount)
        assertTrue(subagent.hasSpecialTool)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = subagent, interrupted = false))

        val viewedImages = buildChatStages(
            listOf(reasoning("r:27:1"), toolBlock("c1"), toolBlock("c2", name = "read_image", imageIds = listOf("img-1"))),
        ).single()
        assertEquals(3, viewedImages.processItemCount)
        assertTrue(viewedImages.hasSpecialTool)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = viewedImages, interrupted = false))

        val plain = buildChatStages(
            listOf(reasoning("r:27:2"), toolBlock("c1"), toolBlock("c2")),
        ).single()
        assertEquals(3, plain.processItemCount)
        assertFalse(plain.hasSpecialTool)
        assertFalse(resolveStageExpanded(override = null, everLive = false, stage = plain, interrupted = false))
    }

    @Test fun textOnlyStageHasNoProcessToFold() {
        val stage = buildChatStages(listOf(text("t:28:0", "只有汇报正文"))).single()
        assertFalse(stage.hasProcess)
        assertTrue(resolveStageExpanded(override = null, everLive = false, stage = stage, interrupted = false))
        assertFalse(resolveStageExpanded(override = false, everLive = true, stage = stage, interrupted = true))
    }

    // ---------- 用户消息文字状态清理 ----------

    @Test fun pendingSpinnerOnlyForSendingAndAccepted() {
        assertTrue(userMessageShowsPending(SendState.SENDING))
        assertTrue(userMessageShowsPending(SendState.ACCEPTED))
        assertFalse(userMessageShowsPending(SendState.SENT))
        assertFalse(userMessageShowsPending(SendState.FAILED))
        assertFalse(userMessageShowsPending(SendState.UNKNOWN))
    }
}
