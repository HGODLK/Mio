package com.deskone.dsh

import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageOrderTranscriptTest {
    private fun event(type: String, time: Long = 1000L) = JSONObject().put("type", type).put("time", time)
    private fun turnStart(turn: Int = 1, time: Long = 1000L) = event("turn.start", time).put("turn", turn)
    private fun turnEnd(kind: String = "completed", time: Long = 5000L) = event("turn.end", time).put("turn", 1).put("reason", JSONObject().put("kind", kind))
    private fun user(text: String = "做点事") = event("user.message", 1000L).put("id", "u-$text").put("source", "user").put("text", text)
    private fun attempt(id: String) = event("assistant.attempt.start", 1000L).put("attemptId", id).put("turn", 1)
    private fun delta(id: String, kind: String, text: String, time: Long = 1100L) = event("assistant.delta", time).put("attemptId", id)
        .put("delta", JSONObject().put("kind", kind).put("text", text))
    private fun call(id: String, name: String, args: JSONObject, time: Long = 2000L) = event("tool.call", time).put("turn", 1)
        .put("callId", id).put("name", name).put("argsJson", args.toString())
    private fun output(id: String, text: String, time: Long = 2100L) = event("tool.output", time).put("callId", id).put("text", text)
    private fun result(id: String, text: String = "", error: Boolean = false, time: Long = 2200L) = event("tool.result", time).put("turn", 1)
        .put("callId", id).put("isError", error).put("text", text).apply { if (error) put("errorText", text) }

    @Test fun keepsInterleavedReasoningToolsAndTextOrder() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(), user(),
                attempt("a1"), delta("a1", "reasoning", "思考 A"),
                delta("a1", "text", "阶段性正文 A", 1200L),
                call("c1", "Bash", JSONObject().put("command", "echo A")),
                call("c2", "Bash", JSONObject().put("command", "echo B")),
                result("c1", "A", time = 2200L), result("c2", "B", time = 2300L),
                attempt("a2"), delta("a2", "reasoning", "思考 B", 2400L),
                delta("a2", "text", "阶段性正文 B", 2500L),
                call("c3", "Write", JSONObject().put("file_path", "out.txt").put("content", "hi"), 2600L),
                result("c3", "ok", time = 2700L),
                attempt("a3"), delta("a3", "text", "最终正文", 2800L),
                turnEnd(time = 5000L),
            ),
        )
        val assistant = transcript.messages().last()
        val kinds = assistant.blocks.map {
            when (it) {
                is ReasoningBlock -> "reasoning:${it.text}"
                is TextBlock -> "text:${it.text}"
                is ToolCallBlock -> "tool:${it.tool.id}"
                else -> it::class.simpleName
            }
        }
        assertEquals(
            listOf(
                "reasoning:思考 A", "text:阶段性正文 A", "tool:c1", "tool:c2",
                "reasoning:思考 B", "text:阶段性正文 B", "tool:c3", "text:最终正文",
            ),
            kinds,
        )
        // 旧字段仍可用于旧调用方，但新 UI 使用有序 blocks。
        assertEquals("阶段性正文 A\n\n阶段性正文 B\n\n最终正文", assistant.content)
        assertEquals("思考 A\n\n思考 B", assistant.thinking)
        assertEquals(listOf("c1", "c2", "c3"), assistant.toolCalls.map { it.id })
    }

    @Test fun concurrentToolsKeepIdsAndApplyOutOfOrderResultsInPlace() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(), user(),
                call("slow", "Bash", JSONObject().put("command", "sleep 2"), 2000L),
                call("fast", "Bash", JSONObject().put("command", "echo fast"), 2100L),
                output("fast", "fa", 2200L), output("fast", "st\n", 2300L),
                result("fast", "fa st\n", time = 2400L),
                output("slow", "working", 2500L), result("slow", "boom", error = true, time = 2600L),
            ),
        )
        val tools = transcript.messages().last().blocks.filterIsInstance<ToolCallBlock>().map { it.tool }
        assertEquals(listOf("slow", "fast"), tools.map { it.id })
        assertEquals(ToolCallStatus.FAILED, tools[0].status)
        assertTrue(tools[0].result.contains("working"))
        assertTrue(tools[0].result.contains("boom"))
        assertEquals(ToolCallStatus.SUCCESS, tools[1].status)
        assertEquals("fa st\n", tools[1].result)
        assertEquals(listOf("tool:slow", "tool:fast"), transcript.messages().last().blocks.map { it.id })
    }

    @Test fun reasoningDurationIsOwnAndStopsWhenToolStarts() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(time = 1000L), user(),
                event("assistant.attempt.start", 1000L).put("attemptId", "a1").put("turn", 1),
                delta("a1", "reasoning", "长思考", 1100L),
                call("c1", "Bash", JSONObject().put("command", "ls"), 1600L),
            ),
        )
        val duringTool = transcript.messages().last().blocks.filterIsInstance<ReasoningBlock>().single()
        assertFalse(duringTool.running)
        assertEquals(500L, duringTool.durationMs)
        transcript.apply(listOf(attempt("a2"), delta("a2", "reasoning", "再想", 3000L), turnEnd(time = 5000L)))
        val final = transcript.messages().last()
        val reasoning = final.blocks.filterIsInstance<ReasoningBlock>()
        assertEquals(2, reasoning.size)
        assertEquals(500L, reasoning[0].durationMs)
        assertEquals(2000L, reasoning[1].durationMs)
        assertEquals(2500L, reasoning.sumOf { it.durationMs })
        assertEquals(4000L, final.durationMs)
        assertFalse(final.thinkingRunning)
    }

    @Test fun reconnectReplayKeepsStableBlockIdsWithoutDuplicates() {
        val events = listOf(
            turnStart(), user(), attempt("a1"), delta("a1", "reasoning", "想"),
            delta("a1", "text", "回复", 1200L), call("c1", "Write", JSONObject().put("file_path", "a.txt").put("content", "x")),
            result("c1", "ok"), turnEnd(),
        )
        val transcript = AgentTranscript()
        transcript.reset(events)
        val first = transcript.messages().last()
        transcript.reset(events)
        val second = transcript.messages().last()
        assertEquals(first.blocks.map { it.id }, second.blocks.map { it.id })
        assertEquals(1, second.toolCalls.size)
        assertEquals(2, transcript.messages().size)
    }

    @Test fun otherToolIsInferredFromRealArguments() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(), call("c1", "other", JSONObject().put("description", "列表").put("command", "ls -la")),
                result("c1", "ok"),
                call("c2", "other", JSONObject().put("file_path", "/root/workspace/新文件.md").put("content", "你好")),
                result("c2", "ok"),
                turnEnd(),
            ),
        )
        val tools = transcript.messages().last().toolCalls
        assertEquals(listOf("bash", "write"), tools.map { it.name })
        assertEquals("运行命令", DshToolPresenter.describe(tools[0].name, tools[0].argumentsJson).verb)
        assertEquals("/root/workspace/新文件.md", tools[1].targetPath)
    }

    @Test fun toolOutputIsBoundedAndTruncationIsExplicit() {
        val transcript = AgentTranscript()
        transcript.reset(listOf(turnStart(), call("c1", "Bash", JSONObject().put("command", "yes"))))
        transcript.apply(listOf(output("c1", "x".repeat(70_000))))
        val tool = transcript.messages().last().toolCalls.single()
        assertEquals(64_000, tool.result.length)
        assertTrue(tool.resultTruncated)
        assertEquals(ToolCallStatus.RUNNING, tool.status)
    }

    @Test fun interruptedAndCancelledToolStatesAreDistinct() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(),
                call("c1", "Bash", JSONObject().put("command", "sleep 99")),
                result("c1", "interrupted", error = true),
                call("c2", "Bash", JSONObject().put("command", "rm x")),
                event("permission.request").put("request", JSONObject().put("requestId", "p1").put("callId", "c2").put("toolName", "Bash")),
                event("permission.settled").put("requestId", "p1").put("outcome", "cancelled"),
                turnEnd("interrupted"),
            ),
        )
        val message = transcript.messages().first { it.toolCalls.isNotEmpty() }
        assertEquals(ToolCallStatus.INTERRUPTED, message.toolCalls[0].status)
        assertEquals(ToolCallStatus.INTERRUPTED, message.toolCalls[1].status)
        assertTrue(message.safetyGate == null)
    }

    @Test fun duplicateToolResultDoesNotDuplicateBlocks() {
        val transcript = AgentTranscript()
        val events = listOf(turnStart(), call("c1", "Read", JSONObject().put("file_path", "a.kt")), result("c1", "text"), turnEnd())
        transcript.reset(events)
        transcript.apply(listOf(result("c1", "text")))
        val message = transcript.messages().last()
        assertEquals(1, message.blocks.filterIsInstance<ToolCallBlock>().size)
        assertEquals("tool:c1", message.blocks.single().id)
    }
}
