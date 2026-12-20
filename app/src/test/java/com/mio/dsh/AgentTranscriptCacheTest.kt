package com.mio.dsh

import com.mio.core.model.ReasoningBlock
import com.mio.core.model.TextBlock
import com.mio.core.model.ToolCallBlock
import com.mio.core.model.ToolCallStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 证明增量折叠按回合/阶段复用实例，且结果与从零重放完全一致。 */
class AgentTranscriptCacheTest {
    @Test fun streamingCommandHasPreviewAndSeparateTimers() {
        val transcript = AgentTranscript()
        fun partial(at: Long) = event("assistant.delta", at).put("attemptId", "a1").put("delta",
            JSONObject().put("kind", "tool-args").put("callId", "c1").put("name", "Bash")
                .put("partialJson", """{"command":"cat > /tmp/build_ppt.py"""))
        transcript.reset(listOf(turnStart(1), attempt(1, "a1"), partial(1200L), partial(1800L)))
        fun current() = transcript.messages().flatMap { it.toolCalls }.single()
        assertTrue(current().generating)
        assertEquals("cat > /tmp/build_ppt.py", current().summary)
        transcript.apply(listOf(call(1, "c1", "Bash", JSONObject().put("command", "cat > /tmp/build_ppt.py"), 2000L)))
        assertFalse(current().generating)
        assertEquals(800L, current().generationMs)
        assertEquals(2000L, current().startedAtMs)
    }


    private fun event(type: String, time: Long = 1000L) = JSONObject().put("type", type).put("time", time)
    private fun turnStart(turn: Int, time: Long = 1000L) = event("turn.start", time).put("turn", turn)
    private fun turnEnd(turn: Int, kind: String = "completed", time: Long = 5000L) =
        event("turn.end", time).put("turn", turn).put("reason", JSONObject().put("kind", kind))
    private fun user(text: String, id: String, time: Long = 1000L) =
        event("user.message", time).put("id", id).put("source", "user").put("text", text)
    private fun attempt(turn: Int, id: String, time: Long = 1000L) =
        event("assistant.attempt.start", time).put("attemptId", id).put("turn", turn)
    private fun delta(id: String, kind: String, text: String, time: Long = 1100L) = event("assistant.delta", time).put("attemptId", id)
        .put("delta", JSONObject().put("kind", kind).put("text", text))
    private fun call(turn: Int, id: String, name: String, args: JSONObject, time: Long = 2000L) = event("tool.call", time).put("turn", turn)
        .put("callId", id).put("name", name).put("argsJson", args.toString())
    private fun result(turn: Int, id: String, text: String = "", error: Boolean = false, time: Long = 2200L) = event("tool.result", time).put("turn", turn)
        .put("callId", id).put("isError", error).put("text", text).apply { if (error) put("errorText", text) }

    private fun completedTurn(turn: Int, question: String, answer: String): List<JSONObject> = listOf(
        turnStart(turn, 1000L * turn),
        user(question, "c-$turn", 1000L * turn),
        attempt(turn, "a-$turn", 1000L * turn + 50),
        delta("a-$turn", "reasoning", "思考 $turn", 1000L * turn + 100),
        delta("a-$turn", "text", answer, 1000L * turn + 200),
        turnEnd(turn, time = 1000L * turn + 500),
    )

    @Test fun 已完成回合在后续推送中保持同一消息实例只重建活跃回合() {
        val transcript = AgentTranscript()
        transcript.reset(completedTurn(1, "问一", "答一") + completedTurn(2, "问二", "答二"))
        val first = transcript.messages()
        assertEquals(4, first.size)
        assertEquals(listOf("u:c-1", "turn-1", "u:c-2", "turn-2"), first.map { it.id })

        // 第 3 轮开始流式输出：前两轮的消息必须是同一个实例。
        transcript.apply(
            listOf(
                turnStart(3, 3000L),
                user("问三", "c-3", 3000L),
                attempt(3, "a-3", 3050L),
                delta("a-3", "reasoning", "正在想", 3100L),
                delta("a-3", "text", "正在", 3200L),
            ),
        )
        val second = transcript.messages()
        assertEquals(6, second.size)
        for (index in 0..3) assertSame("第 ${index + 1} 条旧消息应复用实例", first[index], second[index])
        assertEquals("turn-3", second.last().id)
        assertTrue(second.last().streaming)
        assertEquals("正在", second.last().content)

        // 同一活跃回合继续流式：旧回合与第 3 轮用户消息仍稳定，只有活跃助手消息更新。
        transcript.apply(listOf(delta("a-3", "text", "回答", 3300L)))
        val third = transcript.messages()
        for (index in 0..4) assertSame("第 ${index + 1} 条消息应复用实例", second[index], third[index])
        assertNotSame(second.last(), third.last())
        assertEquals("正在回答", third.last().content)
        assertEquals("turn-3", third.last().id)
    }

    @Test fun 活跃回合内未变化的阶段块复用实例只有所在阶段更新() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(1),
                user("做点事", "c-1"),
                attempt(1, "a1", 1050L),
                delta("a1", "reasoning", "思考", 1100L),
                delta("a1", "text", "阶段一", 1200L),
                call(1, "c1", "Bash", JSONObject().put("command", "echo ok"), 1300L),
                result(1, "c1", "ok", time = 1400L),
                attempt(1, "a2", 1500L),
                delta("a2", "text", "阶段二", 1600L),
            ),
        )
        val first = transcript.messages()
        val active = first.last()
        assertEquals("turn-1", active.id)
        assertEquals(
            listOf("r:a1:1", "t:a1:2", "tool:c1", "t:a2:1"),
            active.blocks.map { it.id },
        )

        transcript.apply(listOf(delta("a2", "text", "继续", 1700L)))
        val second = transcript.messages()
        assertSame("用户消息不变", first[0], second[0])
        val updated = second.last()
        assertEquals("turn-1", updated.id)
        assertEquals("阶段一\n\n阶段二继续", updated.content)
        // 已完成阶段：思考、正文、工具块都是原实例。
        assertSame(active.blocks[0], updated.blocks[0])
        assertSame(active.blocks[1], updated.blocks[1])
        assertSame(active.blocks[2], updated.blocks[2])
        // 只有流式所在的阶段块是新实例，内容接续。
        assertNotSame(active.blocks[3], updated.blocks[3])
        assertEquals("阶段二继续", (updated.blocks[3] as TextBlock).text)
        assertEquals("阶段二", (active.blocks[3] as TextBlock).text)
    }

    @Test fun 迟到事件只重建它所属的旧回合不影响更新的回合() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(1, 1000L),
                user("问一", "c-1", 1000L),
                call(1, "slow", "Bash", JSONObject().put("command", "sleep 2"), 1100L),
                turnEnd(1, time = 1200L),
                turnStart(2, 2000L),
                user("问二", "c-2", 2000L),
                attempt(2, "a-2", 2050L),
                delta("a-2", "text", "答二", 2100L),
                turnEnd(2, time = 2200L),
            ),
        )
        val first = transcript.messages()
        assertEquals(listOf("u:c-1", "turn-1", "u:c-2", "turn-2"), first.map { it.id })
        assertEquals(ToolCallStatus.RUNNING, first[1].toolCalls.single().status)

        // 第 1 轮的工具结果迟到：第 2 轮与两条用户消息不变，只有第 1 轮助手消息重建。
        transcript.apply(listOf(result(1, "slow", "done", time = 3000L)))
        val second = transcript.messages()
        assertSame(first[0], second[0])
        assertNotSame(first[1], second[1])
        assertSame(first[2], second[2])
        assertSame(first[3], second[3])
        assertEquals(ToolCallStatus.SUCCESS, second[1].toolCalls.single().status)
        assertEquals("done", second[1].toolCalls.single().result)
        assertEquals("答二", second[3].content)
    }

    @Test fun 中断通知折叠到上一条助手消息且之后仍保持稳定() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(1, 1000L),
                user("先检查", "c-1", 1000L),
                attempt(1, "a-1", 1050L),
                delta("a-1", "text", "部分回答", 1100L),
                turnEnd(1, "interrupted", 1500L),
            ),
        )
        val first = transcript.messages()
        assertEquals(listOf("u:c-1", "turn-1"), first.map { it.id })
        assertTrue(first[1].interrupted)
        assertFalse(first[1].streaming)

        transcript.apply(
            listOf(
                turnStart(2, 2000L),
                user("继续", "c-2", 2000L),
                attempt(2, "a-2", 2050L),
                delta("a-2", "reasoning", "再想", 2100L),
            ),
        )
        val second = transcript.messages()
        assertEquals(listOf("u:c-1", "turn-1", "u:c-2", "turn-2"), second.map { it.id })
        assertSame(first[0], second[0])
        assertSame("被中断标记的旧回合实例保持稳定", first[1], second[1])
        assertTrue(second[1].interrupted)
        assertEquals("部分回答", second[1].content)
    }

    @Test fun 模型回退值变化时未记录具体模型的回合随之重建() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                event("session.ready").put("model", "m1").put("title", "会话"),
                turnStart(1, 1000L),
                user("问", "c-1", 1000L),
                attempt(1, "a-1", 1050L),
                delta("a-1", "text", "答", 1100L),
                turnEnd(1, time = 1500L),
            ),
        )
        val first = transcript.messages().last()
        assertEquals("m1", first.modelId)
        transcript.apply(listOf(event("model.changed", 1600L).put("model", "m2")))
        val second = transcript.messages().last()
        assertNotSame(first, second)
        assertEquals("m2", second.modelId)
        assertEquals("答", second.content)
    }

    @Test fun 重复调用messages在没有新事件时返回同一个列表实例() {
        val transcript = AgentTranscript()
        transcript.reset(completedTurn(1, "问", "答"))
        val first = transcript.messages()
        assertSame(first, transcript.messages())
        transcript.apply(listOf(event("session.title", 9000L).put("title", "只改标题")))
        val second = transcript.messages()
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals("只改标题", transcript.title)
    }

    @Test fun 分页窗口从最新页扩展到更早页时消息顺序正确且不重复() {
        val turns = listOf(1, 2, 3).map { completedTurn(it, "问$it", "答$it") }
        val transcript = AgentTranscript()
        // 打开会话只加载最新一页（第 3 轮）。
        transcript.reset(turns[2])
        assertEquals(listOf("u:c-3", "turn-3"), transcript.messages().map { it.id })
        // 上翻一页：前置第 2 轮后按完整已加载窗口重新折叠。
        transcript.reset(turns[1] + turns[2])
        assertEquals(listOf("u:c-2", "turn-2", "u:c-3", "turn-3"), transcript.messages().map { it.id })
        // 再上翻到第 1 轮：尾部消息 ID 稳定、顺序不变、不重复。
        transcript.reset(turns[0] + turns[1] + turns[2])
        val expanded = transcript.messages()
        assertEquals(listOf("u:c-1", "turn-1", "u:c-2", "turn-2", "u:c-3", "turn-3"), expanded.map { it.id })
        assertEquals(expanded.size, expanded.map { it.id }.toSet().size)
        assertEquals("答2", expanded[3].content)
        assertEquals("答3", expanded[5].content)
        // 翻页后新的实时事件仍追加在尾部，不影响已前置的旧回合。
        transcript.apply(completedTurn(4, "问4", "答4"))
        val tail = transcript.messages()
        assertEquals(
            listOf("u:c-1", "turn-1", "u:c-2", "turn-2", "u:c-3", "turn-3", "u:c-4", "turn-4"),
            tail.map { it.id },
        )
    }

    @Test
    fun 逐事件增量折叠与从零整份重放结果始终一致() {
        val events = ArrayList<JSONObject>()
        fun add(e: JSONObject) { events += e }
        add(event("session.ready", 1000L).put("model", "m1").put("title", "初始标题"))
        add(turnStart(1, 1000L))
        add(user("帮我看下", "c-1", 1000L))
        add(attempt(1, "a1", 1050L))
        add(delta("a1", "reasoning", "先想一下", 1100L))
        add(delta("a1", "text", "开始处理", 1200L))
        // 工具参数流式草稿，随后被正式 tool.call 覆盖。
        add(
            event("assistant.delta", 1250L).put("attemptId", "a1").put(
                "delta", JSONObject().put("kind", "tool-args").put("callId", "c1").put("name", "Bash").put("partialJson", "{\"command\":\"ls"),
            ),
        )
        add(call(1, "c1", "Bash", JSONObject().put("command", "ls"), 1300L))
        add(event("tool.output", 1350L).put("callId", "c1").put("text", "a\n"))
        add(event("tool.output", 1360L).put("callId", "c1").put("text", "b\n"))
        add(
            event("permission.request", 1400L).put(
                "request",
                JSONObject().put("requestId", "p1").put("toolName", "Bash").put("callId", "c1").put("description", "要执行 ls 吗？"),
            ),
        )
        add(event("permission.settled", 1500L).put("requestId", "p1").put("outcome", "allowed"))
        add(result(1, "c1", "a\nb\n", time = 1600L))
        add(
            event("question.request", 1700L).put(
                "request",
                JSONObject().put("requestId", "q1").put(
                    "questions",
                    JSONArray().put(JSONObject().put("question", "继续吗？").put("options", JSONArray().put(JSONObject().put("label", "继续")))),
                ),
            ),
        )
        add(event("question.settled", 1750L).put("requestId", "q1"))
        add(event("usage", 1800L).put("turn", 1).put("attemptId", "a1").put("usage", JSONObject().put("input", 100).put("output", 20)))
        add(event("model.changed", 1850L).put("model", "m2"))
        add(turnEnd(1, "completed", 2000L))
        // 第 2 轮：流式草稿最终由 canonical 的 assistant.message 定稿。
        add(turnStart(2, 3000L))
        add(user("再改一下", "c-2", 3000L))
        add(attempt(2, "a2", 3050L))
        add(delta("a2", "reasoning", "思考二", 3100L))
        add(delta("a2", "text", "草稿正文", 3200L))
        add(
            event("assistant.message", 3300L).put("attemptId", "a2").put("turn", 2).put("anchor", "anchor-a2").put("model", "m3")
                .put("canonical", true).put("usage", JSONObject().put("input", 50).put("output", 10))
                .put(
                    "blocks",
                    JSONArray().put(JSONObject().put("type", "reasoning").put("text", "思考二定稿"))
                        .put(JSONObject().put("type", "text").put("text", "正文二定稿")),
                ),
        )
        add(event("assistant.attempt.end", 3350L).put("attemptId", "a2").put("outcome", "committed"))
        add(turnEnd(2, "completed", 4000L))
        // 第 3 轮：取消的尝试被标记中断，turn.end 的 interrupted 通知折叠到该助手消息。
        add(turnStart(3, 5000L))
        add(user("继续", "c-3", 5000L))
        add(attempt(3, "a3", 5050L))
        add(delta("a3", "reasoning", "中断前思考", 5100L))
        add(delta("a3", "text", "半截回答", 5200L))
        add(event("assistant.attempt.end", 5300L).put("attemptId", "a3").put("outcome", "cancelled"))
        add(turnEnd(3, "interrupted", 5400L))
        // 第 4 轮：子代理、通知更新、压缩、隐藏工具与用量。
        add(turnStart(4, 6000L))
        add(user("重来", "c-4", 6000L))
        add(attempt(4, "a4", 6050L))
        add(delta("a4", "reasoning", "重新思考", 6100L))
        add(event("subagent.start", 6200L).put("agentId", "sub-1").put("description", "子任务").put("summary", "进行中"))
        add(event("subagent.progress", 6250L).put("agentId", "sub-1").put("summary", "进展").put("lastTool", "Bash"))
        add(event("notice", 6300L).put("level", "info").put("text", "提示").put("key", "k1"))
        add(event("notice", 6350L).put("level", "info").put("text", "提示更新").put("key", "k1"))
        add(event("compaction.start", 6400L))
        add(event("compaction.end", 6450L).put("ok", true).put("postTokens", 88))
        add(call(4, "h1", "TaskCreate", JSONObject().put("subject", "隐藏行"), 6500L))
        add(event("subagent.end", 6600L).put("agentId", "sub-1").put("status", "completed").put("summary", "完成"))
        add(event("usage", 6650L).put("turn", 4).put("anchor", "a4").put("usage", JSONObject().put("input", 7).put("output", 3)))
        add(turnEnd(4, "completed", 7000L))
        add(event("session.title", 7100L).put("title", "整理后的标题"))

        val incremental = AgentTranscript()
        events.forEachIndexed { index, item ->
            incremental.applyEvent(item)
            val fresh = AgentTranscript()
            fresh.reset(events.subList(0, index + 1).toList())
            assertEquals("第 ${index + 1} 个事件（${item.optString("type")}）后增量结果应与整份重放一致", fresh.messages(), incremental.messages())
            assertEquals(fresh.title, incremental.title)
        }
        // 全量重放上的关键语义仍保持：中断标记、工具成功、用量、锚点与标题。
        val messages = incremental.messages()
        val interrupted = messages.first { it.id == "turn-3" }
        assertTrue(interrupted.interrupted)
        assertFalse(interrupted.streaming)
        val firstAssistant = messages.first { it.id == "turn-1" }
        assertEquals(ToolCallStatus.SUCCESS, firstAssistant.toolCalls.single().status)
        assertEquals("a\nb\n", firstAssistant.toolCalls.single().result)
        assertEquals(100L, firstAssistant.inputTokens)
        assertEquals(20L, firstAssistant.outputTokens)
        val secondAssistant = messages.first { it.id == "turn-2" }
        assertEquals("正文二定稿", secondAssistant.content)
        assertEquals("anchor-a2", secondAssistant.nativeAnchor)
        assertEquals("整理后的标题", incremental.title)
        assertEquals(0, incremental.unknownEventTypes.size)
    }
}
