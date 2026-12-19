package com.deskone.dsh

import com.deskone.core.model.MessageRole
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentTranscriptAnchorTest {
    private fun event(type: String, time: Long = 1000L) = JSONObject().put("type", type).put("time", time)

    @Test fun 用户与助手消息保留后端原生锚点且标题只取会话事件() {
        val transcript = AgentTranscript()
        val events = listOf(
            event("session.title").put("title", "整理后的会话标题"),
            event("turn.start").put("turn", 1),
            event("user.message", 1000L).put("id", "client-1").put("anchor", "native-user-1").put("source", "user").put("text", "原始问题"),
            event("assistant.attempt.start", 1100L).put("attemptId", "native-assistant-1").put("turn", 1),
            event("assistant.message", 1500L)
                .put("attemptId", "native-assistant-1")
                .put("anchor", "native-assistant-1")
                .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "回答")))
                .put("canonical", true),
            event("turn.end", 2000L).put("turn", 1).put("reason", JSONObject().put("kind", "completed")),
        )
        transcript.reset(events)
        val messages = transcript.messages()
        val user = messages.first { it.role == MessageRole.USER }
        val assistant = messages.last { it.role == MessageRole.ASSISTANT }
        assertEquals("native-user-1", user.nativeAnchor)
        assertEquals("native-assistant-1", assistant.nativeAnchor)
        assertEquals("整理后的会话标题", transcript.title)

        // 标题更新事件立即生效；空标题不会清掉已整理的标题。
        transcript.apply(listOf(event("session.title", 3000L).put("title", "后端更新后的标题")))
        assertEquals("后端更新后的标题", transcript.title)
        transcript.apply(listOf(event("session.title", 3100L).put("title", "")))
        assertEquals("后端更新后的标题", transcript.title)
    }
}
