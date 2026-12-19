package com.deskone.ui.chat

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 第九章过程头统一排版的纯逻辑测试：尺寸表、槽位几何（各级箭头对齐）、
 * 单行摘要规则、耗时格式化与显隐、状态标签、工具组汇总与命令摘要。
 */
class ProcessHeaderRowTest {

    // ---------- 尺寸表 ----------

    @Test fun metricsMatchChapterNineSpec() {
        assertEquals(32.dp, ProcessMetrics.RowMinHeight)
        assertEquals(16.dp, ProcessMetrics.IconSize)
        assertEquals(20.dp, ProcessMetrics.IconSlotWidth)
        assertEquals(6.dp, ProcessMetrics.IconTextGap)
        assertEquals(28.dp, ProcessMetrics.ChildIndent)
        assertEquals(4.dp, ProcessMetrics.EndMargin)
        assertEquals(28.dp, ProcessMetrics.ChevronHitSize)
        assertEquals(16.dp, ProcessMetrics.ChevronIconSize)
        assertEquals(4.dp, ProcessMetrics.DurationGap)
        assertEquals(12.sp, ProcessMetrics.DurationSize)
        assertEquals(14.sp, ProcessMetrics.TitleSize)
        assertEquals(13.sp, ProcessMetrics.SummarySize)
        assertEquals(180, ProcessMetrics.ChevronDurationMillis)
    }

    // ---------- 右槽几何：各级箭头共用同一条垂直基准线 ----------

    @Test fun chevronSlotAlwaysHugsRightEdgeWithFixedWidth() {
        for (width in listOf(320.dp, 480.dp, 720.dp, 960.dp)) {
            val slots = processHeaderSlots(width, indented = false)
            // 右外边距 4dp，箭头槽 28dp，槽右缘贴整行右缘减去外边距
            assertEquals(width - 4.dp, slots.chevronSlotEnd)
            assertEquals(28.dp, slots.chevronSlotEnd - slots.chevronSlotStart)
            // 箭头中心 = 槽左缘 + 14dp = 整行右缘 - 4dp - 14dp
            assertEquals(slots.chevronSlotStart + 14.dp, slots.chevronCenter)
            assertEquals(width - 18.dp, slots.chevronCenter)
            // 耗时紧贴箭头槽左侧 4dp
            assertEquals(slots.chevronSlotStart - 4.dp, slots.durationEnd)
        }
    }

    @Test fun chevronCenterIsIdenticalAcrossLevels() {
        for (width in listOf(320.dp, 480.dp, 720.dp, 960.dp)) {
            val parent = processHeaderSlots(width, indented = false)
            val child = processHeaderSlots(width, indented = true)
            // 子级只缩进左侧，右侧耗时与箭头槽位不变，中心 X 误差为 0dp（要求 ≤1dp）
            assertEquals(parent.chevronCenter, child.chevronCenter)
            assertEquals(parent.chevronSlotStart, child.chevronSlotStart)
            assertEquals(parent.chevronSlotEnd, child.chevronSlotEnd)
            assertEquals(parent.durationEnd, child.durationEnd)
            assertTrue(abs((parent.chevronCenter - child.chevronCenter).value) <= 1f)
        }
    }

    @Test fun childIndentOnlyMovesLeadingContent() {
        val width = 640.dp
        val parent = processHeaderSlots(width, indented = false)
        val child = processHeaderSlots(width, indented = true)
        assertEquals(0.dp, parent.leadingStart)
        assertEquals(28.dp, child.leadingStart)
        // 文字起点 = 缩进 + 图标槽 20dp + 间距 6dp
        assertEquals(26.dp, parent.textStart)
        assertEquals(54.dp, child.textStart)
        assertEquals(28.dp, child.textStart - parent.textStart)
        // 图标中心 = 缩进 + 10dp，供展开详情引导线使用
        assertEquals(10.dp, processIconCenterX(indented = false))
        assertEquals(38.dp, processIconCenterX(indented = true))
        assertEquals(parent.iconCenter, processIconCenterX(indented = false))
        assertEquals(child.iconCenter, processIconCenterX(indented = true))
        // 右侧槽位完全不受缩进影响
        assertEquals(parent.durationEnd, child.durationEnd)
        assertEquals(parent.chevronSlotStart, child.chevronSlotStart)
    }

    @Test fun detailIndentAddsOneChildStepPerLevel() {
        assertEquals(28.dp, processDetailIndent(indented = false))
        assertEquals(56.dp, processDetailIndent(indented = true))
    }

    // ---------- 单行摘要 ----------

    @Test fun normalizeSummaryCollapsesWhitespaceAndLineBreaks() {
        assertEquals("运行命令 echo 1 > out.txt", normalizeProcessSummary("  运行命令\n\techo  1 > out.txt \n"))
        assertEquals("a b c", normalizeProcessSummary("a\r\n\r\nb\tc"))
        assertEquals("", normalizeProcessSummary("   \n\t  "))
        assertEquals("", normalizeProcessSummary(null))
        assertEquals("", normalizeProcessSummary(""))
    }

    @Test fun elideSummaryKeepsShortTextUntouched() {
        assertEquals("思考过程", elideProcessSummary(" 思考过程 "))
        assertEquals("abc", elideProcessSummary("abc", maxCodePoints = 3))
        assertEquals("", elideProcessSummary("   ", maxCodePoints = 3))
    }

    @Test fun elideSummaryTruncatesAndAppendsEllipsis() {
        assertEquals("abc…", elideProcessSummary("abcdef", maxCodePoints = 4))
        assertEquals("…", elideProcessSummary("abc", maxCodePoints = 1))
        assertEquals("", elideProcessSummary("abc", maxCodePoints = 0))
        // 硬上限：240 个码点，其中最后一个是省略号
        val hard = elideProcessSummary("a".repeat(500))
        assertEquals(ProcessSummaryHardLimit, hard.codePointCount(0, hard.length))
        assertTrue(hard.endsWith("…"))
    }

    @Test fun elideSummaryDoesNotSplitSurrogatePairs() {
        val emoji = "😀"
        assertEquals(2, emoji.length)
        val elided = elideProcessSummary(emoji.repeat(4), maxCodePoints = 3)
        assertEquals("$emoji$emoji…", elided)
        // 两个 emoji 保留为完整代理对（各 2 个 UTF-16 单元）再追加一个省略号，没有落单代理项
        assertEquals(5, elided.length)
        assertEquals(3, elided.codePointCount(0, elided.length))
        assertEquals("😀😀…".codePointCount(0, "😀😀…".length), elided.codePointCount(0, elided.length))
    }

    // ---------- 耗时格式化与显隐 ----------

    @Test fun toolDurationFormatting() {
        assertEquals("不到 0.1 秒", formatToolDuration(0))
        assertEquals("不到 0.1 秒", formatToolDuration(99))
        assertEquals("0.1 秒", formatToolDuration(100))
        assertEquals("4.2 秒", formatToolDuration(4_200))
        assertEquals("9.5 秒", formatToolDuration(9_500))
        assertEquals("10 秒", formatToolDuration(10_000))
        assertEquals("1 分 5 秒", formatToolDuration(65_000))
    }

    @Test fun turnDurationFormatting() {
        assertEquals("1 秒", formatTurnDuration(1))
        assertEquals("1 秒", formatTurnDuration(999))
        assertEquals("48 秒", formatTurnDuration(48_400))
        assertEquals("1 分 0 秒", formatTurnDuration(60_000))
        assertEquals("2 分 30 秒", formatTurnDuration(150_000))
    }

    @Test fun thinkingDurationOnlyShownWhenMeaningful() {
        // 运行中：有真实起点才显示“已思考 …”；结束后不足 1 秒不显示
        assertNull(thinkingDurationText(0, running = true))
        assertEquals("已思考 0.5 秒", thinkingDurationText(500, running = true))
        assertNull(thinkingDurationText(0, running = false))
        assertNull(thinkingDurationText(999, running = false))
        // 10 秒以内走 0.1 秒精度格式：满 1 秒显示为“1.0 秒”
        assertEquals("1.0 秒", thinkingDurationText(1_000, running = false))
        assertEquals("1.2 秒", thinkingDurationText(1_200, running = false))
    }

    @Test fun toolDurationFollowsStatus() {
        // 运行中：显示实时耗时，起点未知时留空
        assertNull(toolDurationText(ToolCallStatus.RUNNING, durationMs = 0, liveMs = 0))
        assertEquals("0.5 秒", toolDurationText(ToolCallStatus.RUNNING, durationMs = 0, liveMs = 500))
        // 成功：满 1 秒才显示记录耗时
        assertNull(toolDurationText(ToolCallStatus.SUCCESS, durationMs = 999, liveMs = 999))
        assertEquals("1.0 秒", toolDurationText(ToolCallStatus.SUCCESS, durationMs = 1_000, liveMs = 1_000))
        // 其余状态由状态标签表达，不叠加耗时
        assertNull(toolDurationText(ToolCallStatus.FAILED, durationMs = 5_000, liveMs = 5_000))
        assertNull(toolDurationText(ToolCallStatus.DENIED, durationMs = 5_000, liveMs = 5_000))
        assertNull(toolDurationText(ToolCallStatus.INTERRUPTED, durationMs = 5_000, liveMs = 5_000))
        assertNull(toolDurationText(ToolCallStatus.WAITING_APPROVAL, durationMs = 0, liveMs = 0))
    }

    // ---------- 状态标签 ----------

    @Test fun toolStatusLabelsUseSemanticTones() {
        assertNull(toolStatusLabel(ToolCallStatus.RUNNING))
        assertNull(toolStatusLabel(ToolCallStatus.SUCCESS))
        assertEquals(ProcessStatus("等待确认", ProcessTone.APPROVAL), toolStatusLabel(ToolCallStatus.WAITING_APPROVAL))
        assertEquals(ProcessStatus("失败", ProcessTone.DANGER), toolStatusLabel(ToolCallStatus.FAILED))
        assertEquals(ProcessStatus("已拒绝", ProcessTone.MUTED), toolStatusLabel(ToolCallStatus.DENIED))
        assertEquals(ProcessStatus("已中断", ProcessTone.MUTED), toolStatusLabel(ToolCallStatus.INTERRUPTED))
    }

    @Test fun delegateStatusLabelsCoverEveryState() {
        assertEquals(ProcessStatus("已完成", ProcessTone.MUTED), delegateStatusLabel(ToolCallStatus.SUCCESS))
        assertEquals(ProcessStatus("运行中", ProcessTone.ACCENT), delegateStatusLabel(ToolCallStatus.RUNNING))
        assertEquals(ProcessStatus("等待确认", ProcessTone.APPROVAL), delegateStatusLabel(ToolCallStatus.WAITING_APPROVAL))
        assertEquals(ProcessStatus("已拒绝", ProcessTone.MUTED), delegateStatusLabel(ToolCallStatus.DENIED))
        assertEquals(ProcessStatus("失败", ProcessTone.DANGER), delegateStatusLabel(ToolCallStatus.FAILED))
        assertEquals(ProcessStatus("已中断", ProcessTone.MUTED), delegateStatusLabel(ToolCallStatus.INTERRUPTED))
    }

    // ---------- 工具组汇总 / 命令摘要 / 轮次总开关标题 ----------

    private fun tool(id: String, name: String, args: String, status: ToolCallStatus = ToolCallStatus.SUCCESS) =
        ToolCallState(id = id, name = name, argumentsJson = args, status = status)

    @Test fun toolGroupSummaryCountsCommandsAndSearches() {
        val tools = listOf(
            tool("1", "bash", """{"command":"echo 1"}"""),
            tool("2", "bash", """{"command":"echo 2"}"""),
            tool("3", "grep", """{"pattern":"TODO"}"""),
        )
        assertEquals("执行了 2 个命令，搜索了 1 次", summarizeToolGroup(tools))
    }

    @Test fun toolGroupSummaryCountsFilesReadsAndOthers() {
        val tools = listOf(
            tool("1", "bash", """{"command":"echo 1"}"""),
            tool("2", "bash", """{"command":"echo 2"}"""),
            tool("3", "write", """{"file_path":"a.kt","content":"x"}"""),
            tool("4", "write", """{"file_path":"a.kt","content":"y"}"""),
            tool("5", "read", """{"file_path":"b.kt"}"""),
            tool("6", "grep", """{"pattern":"x"}"""),
            tool("7", "todo_write", """{"todos":[]}"""),
        )
        // 同一文件的两次写入只算 1 个文件；读取、搜索、其它工具分别计数
        assertEquals("执行了 2 个命令，修改了 1 个文件，读取了 1 项内容，搜索了 1 次，调用了 1 个工具", summarizeToolGroup(tools))
    }

    @Test fun compactCommandSummaryDropsCdPrefixAndHeredocTail() {
        assertEquals("echo 1", compactCommandSummary("cd /tmp/work && echo 1"))
        assertEquals("cat", compactCommandSummary("cat <<'EOF'\nhello\nEOF"))
        assertEquals("echo hi", compactCommandSummary("\n  echo hi  \nnext line"))
        assertEquals("", compactCommandSummary("   \n  "))
    }

    @Test fun processToggleSummaryCoversRunningAndIdleStates() {
        assertEquals("正在思考 · 已调用 2 个工具", buildProcessSummary(reasoningCount = 1, toolCount = 2, running = true))
        assertEquals("正在执行工具（2）", buildProcessSummary(reasoningCount = 0, toolCount = 2, running = true))
        assertEquals("正在思考", buildProcessSummary(reasoningCount = 1, toolCount = 0, running = true))
        assertEquals("思考与 2 次工具调用", buildProcessSummary(reasoningCount = 1, toolCount = 2, running = false))
        assertEquals("调用了 2 个工具", buildProcessSummary(reasoningCount = 0, toolCount = 2, running = false))
        assertEquals("思考过程（2 段）", buildProcessSummary(reasoningCount = 2, toolCount = 0, running = false))
        assertEquals("思考过程", buildProcessSummary(reasoningCount = 1, toolCount = 0, running = false))
    }
}
