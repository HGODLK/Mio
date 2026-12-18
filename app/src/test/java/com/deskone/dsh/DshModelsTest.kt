package com.deskone.dsh

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DshModelsTest {
    @Test fun parsesKnownHostEmitEventsAndPreservesUnknown() {
        val summary = JSONObject().put("sessionId", "s1").put("updatedAt", 123L).put("running", true)
            .put("blank", false).put("agentAvailable", true)
            .put("projections", JSONObject().put("title", "标题"))
        val added = HostEvent.fromFrame(emit("api-session/added", summary))
        assertTrue(added is HostEvent.SessionAdded)
        assertEquals("s1", (added as HostEvent.SessionAdded).summary.sessionId)
        assertEquals("标题", added.summary.title)
        assertEquals("s1", (HostEvent.fromFrame(emit("api-session/removed", "s1")) as HostEvent.SessionRemoved).sessionId)
        val status = HostEvent.fromFrame(emit("api-session/status", "s1", true)) as HostEvent.SessionStatus
        assertEquals("s1", status.sessionId)
        assertTrue(status.running)
        assertEquals(456L, (HostEvent.fromFrame(emit("api-session/activity", "s1", 456L)) as HostEvent.SessionActivity).updatedAt)
        assertEquals("boom", (HostEvent.fromFrame(emit("api-session/error", "s1", "boom")) as HostEvent.SessionError).message)
        assertEquals("REF", (HostEvent.fromFrame(emit("credentials/reference-updated", "REF")) as HostEvent.CredentialUpdated).ref)
        val settings = HostEvent.fromFrame(emit("settings/document-updated", "general", 9)) as HostEvent.SettingsUpdated
        assertEquals("general", settings.namespace)
        assertEquals(9, settings.revision)
        val unknown = HostEvent.fromFrame(emit("plugin/changed", 1)) as HostEvent.Unknown
        assertEquals("plugin/changed", unknown.event)
    }

    @Test fun parsesApprovalQuestionCancelAndUnknownWaterfall() {
        val approval = HostEvent.fromFrame(JSONObject()
            .put("type", "waterfall")
            .put("event", "approval/request")
            .put("eventId", "e1")
            .put("agentId", "s1")
            .put("request", JSONObject().put("toolName", "bash").put("callId", "c1").put("reason", "run")
                .put("displayReason", JSONObject().put("en", "Run command?").put("zh", "要执行命令吗？")))) as HostEvent.ApprovalRequested
        assertEquals("bash", approval.request.toolName)
        assertEquals("要执行命令吗？", approval.request.describe("zh"))
        assertEquals("e1", approval.eventId)

        val question = HostEvent.fromFrame(JSONObject()
            .put("type", "waterfall")
            .put("event", "user-questions/request")
            .put("eventId", "e2")
            .put("agentId", "s1")
            .put("request", JSONObject().put("wait", JSONObject().put("callId", "c2").put("timed", true))
                .put("questions", JSONArray().put(JSONObject().put("id", "q1").put("question", "继续吗？")
                    .put("options", JSONArray().put(JSONObject().put("label", "是"))))))) as HostEvent.UserQuestionRequested
        assertEquals("e2", question.eventId)
        assertEquals("q1", question.request.questions.single().id)
        assertEquals("是", question.request.questions.single().options.single().label)
        assertEquals("c2", question.request.waitCallId)
        assertTrue(question.request.timed)

        val cancel = HostEvent.fromFrame(JSONObject().put("type", "cancel").put("eventId", "e1")) as HostEvent.Cancelled
        assertEquals("e1", cancel.eventId)

        val unknown = HostEvent.fromFrame(JSONObject()
            .put("type", "waterfall").put("event", "future/request").put("eventId", "e3").put("agentId", "s1")) as HostEvent.Unknown
        assertEquals("future/request", unknown.event)
        assertEquals("e3", unknown.eventId)
    }

    private fun emit(name: String, vararg args: Any?): JSONObject = JSONObject()
        .put("type", "emit")
        .put("event", name)
        .put("args", JSONArray(args.toList()))
}
