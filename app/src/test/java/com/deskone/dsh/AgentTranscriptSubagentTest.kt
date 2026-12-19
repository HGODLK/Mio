package com.deskone.dsh

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主对话与子代理 lane 的隔离：子代理自己的事件不混入普通对话，审批/提问仍可被正确识别。 */
class AgentTranscriptSubagentTest {
    private fun event(type: String, time: Long = 1000L) = JSONObject().put("type", type).put("time", time)

    @Test fun 子代理lane事件不混入主对话且子代理自己的记录单独折叠() {
        val main = AgentTranscript()
        val lane = AgentTranscript(lane = true)
        val parentCall = event("tool.call", 1100L).put("seq", 2).put("turn", 1).put("callId", "call-1")
            .put("name", "Agent").put("argsJson", JSONObject().put("description", "调研").toString())
        val start = event("subagent.start", 1200L).put("agentId", "agent-1").put("parentCallId", "call-1")
            .put("description", "调研").put("kind", "Explore").put("model", "m1")
        val laneAssistant = event("assistant.message", 1500L).put("parentCallId", "call-1").put("attemptId", "sub-1").put("seq", 3)
            .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "子代理回答")))
        val laneTool = event("tool.call", 1600L).put("parentCallId", "call-1").put("callId", "t1").put("name", "Bash")
            .put("argsJson", JSONObject().put("command", "ls").toString())

        main.reset(listOf(event("turn.start").put("turn", 1), parentCall, start, laneAssistant, laneTool))
        lane.reset(listOf(laneAssistant, laneTool))

        val messages = main.messages()
        assertTrue(messages.none { it.content.contains("子代理回答") })
        assertTrue(messages.flatMap { it.toolCalls }.none { it.id == "t1" })
        // 主对话仍保留主代理自己的委派工具行。
        assertEquals("subagent", messages.flatMap { it.toolCalls }.first { it.id == "call-1" }.name)

        assertTrue(lane.messages().any { it.content.contains("子代理回答") })
        assertTrue(lane.messages().flatMap { it.toolCalls }.any { it.id == "t1" })
    }

    @Test fun 子代理审批与提问不挂到主对话消息上但仍保持待处理() {
        val main = AgentTranscript()
        val approval = event("permission.request", 1200L).put(
            "request",
            JSONObject().put("requestId", "p-sub").put("agentId", "agent-1").put("callId", "t-lane")
                .put("toolName", "Bash").put("input", JSONObject().put("command", "rm -rf build"))
                .put("description", "子代理要执行命令"),
        )
        main.reset(
            listOf(
                event("turn.start").put("turn", 1),
                event("assistant.message").put("seq", 2).put("attemptId", "a1").put("canonical", true)
                    .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "主代理回复"))),
                approval,
            ),
        )
        assertTrue(main.messages().all { it.safetyGate == null })
        assertEquals("p-sub", main.pendingApprovals.single().eventId)
        main.apply(listOf(event("permission.settled", 1300L).put("requestId", "p-sub").put("outcome", "allow-once")))
        assertTrue(main.pendingApprovals.isEmpty())
        assertNull(main.messages().firstOrNull { it.safetyGate != null })
    }

    @Test fun 主代理普通审批与提问仍挂在主对话消息上() {
        val main = AgentTranscript()
        main.reset(
            listOf(
                event("turn.start").put("turn", 1),
                event("tool.call").put("seq", 2).put("turn", 1).put("callId", "c1").put("name", "Bash")
                    .put("argsJson", JSONObject().put("command", "ls").toString()),
                event("permission.request", 1200L).put(
                    "request",
                    JSONObject().put("requestId", "p1").put("callId", "c1").put("toolName", "Bash"),
                ),
                event("question.request", 1300L).put(
                    "request",
                    JSONObject().put("requestId", "q1").put(
                        "questions",
                        JSONArray().put(JSONObject().put("question", "继续吗？")),
                    ),
                ),
            ),
        )
        val message = main.messages().last()
        assertEquals("p1", message.safetyGate?.id)
        assertEquals("继续吗？", message.questionGate?.question)
    }
}