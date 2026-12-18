package com.deskone.dsh

import com.deskone.core.model.GateStatus
import com.deskone.core.model.ToolCallStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DshTranscriptTest {
    @Test fun foldsTurnReasoningToolsDurationAndModel() {
        val transcript = DshTranscript()
        transcript.applyEvent(userEvent(1, 1_000, "你好"))
        transcript.applyEvent(event(2, 1_000, "turn/start", JSONObject().put("turn", 0)))
        val arguments = JSONObject().put("command", "str_replace").put("path", "src/A.kt")
            .put("old_str", "a\nb").put("new_str", "a\nc\nd").toString()
        val assistant = JSONObject().put("turn", 0).put("step", 0).put("message", JSONObject()
            .put("role", "assistant")
            .put("source", JSONObject().put("kind", "model").put("model", "deepseek-chat"))
            .put("content", JSONArray()
                .put(JSONObject().put("type", "reasoning").put("text", "先看看"))
                .put(JSONObject().put("type", "text").put("text", "改好了"))
                .put(JSONObject().put("type", "tool-call").put("id", "c1").put("name", "str_replace_editor").put("arguments", arguments))))
        transcript.applyEvent(event(3, 2_000, "assistant/message", assistant))
        transcript.applyEvent(event(4, 2_000, "tool/call", JSONObject().put("turn", 0).put("step", 0)
            .put("callId", "c1").put("name", "str_replace_editor").put("arguments", arguments)))
        transcript.applyEvent(event(5, 5_000, "tool/result", JSONObject().put("turn", 0).put("step", 0)
            .put("message", JSONObject().put("role", "tool").put("toolCallId", "c1").put("isError", false)
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "ok"))))))
        transcript.applyEvent(event(6, 5_500, "model/selection", JSONObject().put("provider", "deepseek").put("model", "deepseek-chat")))
        transcript.applyEvent(event(7, 6_000, "turn/end", JSONObject().put("turn", 0)
            .put("reason", JSONObject().put("kind", "completed"))))

        val messages = transcript.messages()
        assertEquals(2, messages.size)
        assertEquals("你好", messages[0].content)
        val reply = messages[1]
        assertEquals("改好了", reply.content)
        assertEquals("先看看", reply.thinking)
        assertEquals(5_000L, reply.durationMs)
        assertEquals("deepseek-chat", reply.modelId)
        assertEquals(1, reply.toolCalls.size)
        val tool = reply.toolCalls.single()
        assertEquals("c1", tool.id)
        assertEquals("str_replace_editor", tool.name)
        assertEquals(ToolCallStatus.SUCCESS, tool.status)
        assertEquals("src/A.kt", tool.targetPath)
        assertEquals(2, tool.diff?.added)
        assertEquals(1, tool.diff?.deleted)
        assertEquals(3_000L, tool.durationMs)
    }

    @Test fun toolNameMappingMatchesUpstreamVerbs() {
        assertEquals("运行", DshToolPresenter.describe("bash", JSONObject().put("command", "ls").toString()).verb)
        assertEquals("读取", DshToolPresenter.describe("str_replace_editor", JSONObject().put("command", "view").put("path", "a").toString()).verb)
        assertEquals("写入", DshToolPresenter.describe("str_replace_editor", JSONObject().put("command", "create").put("path", "a").toString()).verb)
        assertEquals("编辑", DshToolPresenter.describe("str_replace_editor", JSONObject().put("command", "str_replace").put("path", "a").toString()).verb)
        assertEquals("搜索", DshToolPresenter.describe("grep", JSONObject().put("pattern", "x").toString()).verb)
        assertEquals("搜索", DshToolPresenter.describe("glob", JSONObject().put("pattern", "*.kt").toString()).verb)
        assertEquals("搜索网页", DshToolPresenter.describe("web_search", JSONObject().put("query", "q").toString()).verb)
        assertEquals("打开网页", DshToolPresenter.describe("web_fetch", JSONObject().put("url", "https://a").toString()).verb)
        assertEquals("更新计划", DshToolPresenter.describe("todo_write", JSONObject().put("todos", JSONArray()).toString()).verb)
        assertEquals("custom_tool", DshToolPresenter.describe("custom_tool", "{}").verb)
    }

    @Test fun snapshotCursorDeduplicatesAndResyncKeepsNewerEvents() {
        val transcript = DshTranscript()
        val snapshot = SessionSnapshot(
            sessionId = "s1",
            header = SessionHeader("s1", 4, 0, false, null, null, null, null),
            cursor = 5,
            events = listOf(event(4, 1, "turn/start", JSONObject().put("turn", 0)), event(5, 2, "turn/end", JSONObject().put("turn", 0))),
            hasMore = false,
            assistantRevision = null,
            activeAttempt = null,
        )
        transcript.applySnapshot(snapshot)
        assertEquals(5, transcript.cursor)
        assertFalse(transcript.applyEvent(event(5, 2, "turn/end", JSONObject())))
        assertFalse(transcript.applyEvent(event(4, 1, "turn/start", JSONObject())))
        assertTrue(transcript.applyEvent(event(6, 3, "session/title", JSONObject().put("title", "新标题"))))
        val resync = snapshot.copy(cursor = 4, events = listOf(event(4, 1, "turn/start", JSONObject().put("turn", 0))))
        transcript.applySnapshot(resync, resync = true)
        assertEquals(6, transcript.cursor)
        assertTrue(transcript.events.any { it.seq == 6 })
        assertEquals("新标题", transcript.title)
    }

    @Test fun streamingDraftIsReplacedByDurableMessage() {
        val transcript = DshTranscript()
        transcript.applyEvent(event(1, 1_000, "turn/start", JSONObject().put("turn", 0)))
        assertTrue(transcript.applyStreamFrame(AssistantStreamFrame.fromJson(JSONObject()
            .put("type", "start").put("attemptId", "a1").put("turn", 0).put("step", 0).put("startedAfterSeq", 1))))
        assertTrue(transcript.applyStreamFrame(AssistantStreamFrame.fromJson(JSONObject()
            .put("type", "chunk").put("attemptId", "a1").put("index", 0)
            .put("chunk", JSONObject().put("type", "reasoning-delta").put("text", "想")))))
        assertTrue(transcript.applyStreamFrame(AssistantStreamFrame.fromJson(JSONObject()
            .put("type", "chunk").put("attemptId", "a1").put("index", 1)
            .put("chunk", JSONObject().put("type", "text-delta").put("text", "草稿")))))
        assertTrue(transcript.applyStreamFrame(AssistantStreamFrame.fromJson(JSONObject()
            .put("type", "chunk").put("attemptId", "a1").put("index", 2)
            .put("chunk", JSONObject().put("type", "text-delta").put("text", "正文")))))
        assertEquals("草稿正文", transcript.messages().last().content)
        assertTrue(transcript.messages().last().streaming)

        val durable = JSONObject().put("turn", 0).put("step", 0).put("message", JSONObject()
            .put("role", "assistant").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "最终正文"))))
        assertTrue(transcript.applyEvent(event(2, 2_000, "assistant/message", durable)))
        val messages = transcript.messages()
        assertEquals(1, messages.size)
        assertEquals("最终正文", messages.single().content)
    }

    @Test fun pendingApprovalAttachesToMatchingToolAndCanBeCancelled() {
        val transcript = DshTranscript()
        transcript.applyEvent(event(1, 1_000, "turn/start", JSONObject().put("turn", 0)))
        transcript.applyEvent(event(2, 1_000, "tool/call", JSONObject().put("turn", 0).put("step", 0)
            .put("callId", "c1").put("name", "bash").put("arguments", JSONObject().put("command", "rm -rf build").toString())))
        transcript.applyApproval(ApprovalRequest("ev1", "s1", "bash", "c1", "needs approval",
            mapOf("zh" to "需要确认"), JSONObject()))
        val assistant = transcript.messages().last()
        assertEquals(GateStatus.PENDING, assistant.safetyGate?.status)
        assertEquals("ev1", assistant.safetyGate?.id)
        assertEquals(ToolCallStatus.WAITING_APPROVAL, assistant.toolCalls.single().status)
        transcript.cancelApproval("ev1")
        assertNull(transcript.messages().last().safetyGate)
    }

    private fun userEvent(seq: Int, time: Long, text: String): SessionLogEvent = event(seq, time, "user/message", JSONObject()
        .put("role", "user")
        .put("source", JSONObject().put("kind", "user"))
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))))

    private fun event(seq: Int, time: Long, type: String, data: JSONObject): SessionLogEvent = SessionLogEvent(
        seq = seq,
        time = time,
        type = type,
        data = data,
        raw = JSONObject().put("seq", seq).put("time", time).put("type", type).put("data", data),
    )
}
