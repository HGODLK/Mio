package com.deskone.dsh

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTranscriptTest {
    private fun user(seq: Int, text: String, id: String = "c1", source: String = "user") = JSONObject()
        .put("type", "user.message").put("id", id).put("seq", seq).put("time", 1L)
        .put("source", source).put("text", text)

    private fun call(seq: Int, callId: String, name: String, args: JSONObject, presentation: JSONObject? = null) = JSONObject()
        .put("type", "tool.call").put("seq", seq).put("turn", 1).put("callId", callId).put("name", name)
        .put("argsJson", args.toString()).put("time", 2L)
        .apply { if (presentation != null) put("presentation", presentation) }

    private fun result(seq: Int, callId: String, text: String = "", error: Boolean = false, presentation: JSONObject? = null) = JSONObject()
        .put("type", "tool.result").put("seq", seq).put("turn", 1).put("callId", callId)
        .put("isError", error).put("time", 3L).put("text", text)
        .apply {
            if (error) put("errorText", text)
            if (presentation != null) put("presentation", presentation)
        }

    private fun turnStart(turn: Int = 1) = JSONObject().put("type", "turn.start").put("turn", turn).put("time", 1L)
    private fun turnEnd(kind: String = "completed", turn: Int = 1) = JSONObject()
        .put("type", "turn.end").put("turn", turn).put("time", 9L).put("reason", JSONObject().put("kind", kind))

    @Test fun replyStreamsAsDraftThenSettlesIntoDurableMessage() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(),
                user(1, "hi"),
                JSONObject().put("type", "assistant.attempt.start").put("attemptId", "a1").put("turn", 1).put("step", 1),
                JSONObject().put("type", "assistant.delta").put("attemptId", "a1").put("index", 0)
                    .put("delta", JSONObject().put("kind", "text").put("text", "On it.")),
            ),
        )
        assertTrue(transcript.running)
        val draft = transcript.messages().last()
        assertEquals("On it.", draft.content)
        assertTrue(draft.streaming)
        assertEquals("hi", transcript.messages().first().content)

        transcript.apply(
            listOf(
                JSONObject().put("type", "assistant.message").put("seq", 2).put("attemptId", "a1").put("time", 3L)
                    .put("canonical", true)
                    .put("blocks", JSONArray()
                        .put(JSONObject().put("type", "reasoning").put("text", ""))
                        .put(JSONObject().put("type", "text").put("text", "Done."))),
                turnEnd(),
            ),
        )
        val reply = transcript.messages().last()
        assertEquals("Done.", reply.content)
        assertFalse(reply.streaming)
        assertEquals(8L, reply.durationMs)
    }

    @Test fun claudeCodexAndAcpToolNamesMapToDshTools() {
        assertEquals("bash", AgentToolNormalizer.normalize("Bash", JSONObject().put("command", "ls").toString()).name)
        assertEquals("bash", AgentToolNormalizer.normalize("shell", JSONObject().put("command", JSONArray().put("ls").put("-la")).toString()).name)
        val execute = AgentToolNormalizer.normalize("execute", JSONObject().put("command", "pwd").toString())
        assertEquals("bash", execute.name)
        assertTrue(JSONObject(execute.argumentsJson).getString("command") == "pwd")
        assertEquals("edit", AgentToolNormalizer.normalize("Edit", JSONObject().put("file_path", "a.kt").toString()).name)
        val bash = DshToolPresenter.describe("bash", execute.argumentsJson)
        assertEquals("运行命令", bash.verb)
    }

    @Test fun hiddenTaskToolsDoNotDrawRowsAndTodosUpdateTheDock() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(),
                call(2, "t", "TaskCreate", JSONObject().put("subject", "x")),
                JSONObject().put("type", "todo.write")
                    .put("items", JSONArray().put(JSONObject().put("content", "x").put("status", "pending"))),
            ),
        )
        assertTrue(transcript.messages().none { it.toolCalls.isNotEmpty() })
        assertEquals("x", transcript.todos.single().content)
    }

    @Test fun permissionWaitsOnItsToolRowAndIsDeclined() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(),
                call(2, "t", "Bash", JSONObject().put("command", "rm -rf build")),
                JSONObject().put("type", "permission.request").put(
                    "request",
                    JSONObject().put("requestId", "p1").put("toolName", "Bash").put("callId", "t")
                        .put("description", "要运行 rm -rf build 吗？")
                        .put("options", JSONArray()
                            .put(JSONObject().put("id", "y").put("kind", "allow-once"))
                            .put(JSONObject().put("id", "n").put("kind", "reject"))),
                ),
            ),
        )
        val waiting = transcript.messages().single()
        assertEquals("p1", waiting.safetyGate?.id)
        assertEquals("bash", waiting.toolCalls.single().name)
        assertEquals("运行命令", DshToolPresenter.describe(waiting.toolCalls.single().name, waiting.toolCalls.single().argumentsJson).verb)

        transcript.apply(
            listOf(
                JSONObject().put("type", "permission.settled").put("requestId", "p1").put("outcome", "rejected"),
                result(3, "t", text = "denied", error = true),
            ),
        )
        val settled = transcript.messages().single()
        assertNull(settled.safetyGate)
        assertTrue(transcript.pendingApprovals.isEmpty())
    }

    @Test fun questionRequestBecomesQuestionGateAndSettles() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(),
                JSONObject().put("type", "question.request").put("time", 1000L).put(
                    "request",
                    JSONObject().put("requestId", "q").put(
                        "questions",
                        JSONArray().put(JSONObject().put("question", "Ready to code?").put("detail", "# Plan")
                            .put("options", JSONArray().put(JSONObject().put("label", "Yes")).put(JSONObject().put("label", "Keep planning")))
                            .put("intent", JSONObject().put("kind", "plan-review"))),
                    ),
                ),
            ),
        )
        val gate = transcript.messages().last().questionGate
        assertNotNull(gate)
        assertEquals("Ready to code?", gate!!.question)
        assertEquals(listOf("Yes", "Keep planning"), gate.options.map { it.label })
        transcript.apply(listOf(JSONObject().put("type", "question.settled").put("requestId", "q")))
        assertTrue(transcript.messages().none { it.questionGate != null })
    }

    @Test fun unknownEventTypesAreKeptWithoutCrashing() {
        val transcript = AgentTranscript()
        transcript.reset(listOf(JSONObject().put("type", "something.new").put("x", 1)))
        assertTrue(transcript.unknownEventTypes.contains("something.new"))
        assertNull(transcript.messages().firstOrNull()?.content?.takeIf { it.isNotEmpty() })
    }

    @Test fun editToolResultCarriesDiffCounts() {
        val transcript = AgentTranscript()
        transcript.reset(
            listOf(
                turnStart(),
                call(2, "e", "Edit", JSONObject().put("file_path", "src/A.kt").put("old_string", "a").put("new_string", "b")),
                result(3, "e", text = "ok"),
                turnEnd(),
            ),
        )
        val tool = transcript.messages().single().toolCalls.single()
        assertEquals("edit", tool.name)
        assertEquals(1, tool.diff?.added)
        assertEquals(1, tool.diff?.deleted)
        assertEquals("编辑文件", DshToolPresenter.describe(tool.name, tool.argumentsJson).verb)
    }
    @Test fun interruptedProcessSurvivesNextTurnWithReusedAttempt() {
        val transcript = AgentTranscript()
        fun delta(kind: String, text: String) = JSONObject().put("type", "assistant.delta").put("attemptId", "same")
            .put("delta", JSONObject().put("kind", kind).put("text", text))
        transcript.reset(listOf(turnStart(), user(1, "先检查"), call(2, "a", "bash", JSONObject()),
            result(3, "a", "done"), delta("reasoning", "检查中"), delta("text", "部分回答")))
        assertEquals("检查中", transcript.messages().last().thinking)
        transcript.apply(listOf(JSONObject().put("type", "assistant.attempt.end").put("attemptId", "same")
            .put("outcome", "cancelled"), turnEnd("interrupted"), turnStart(2), user(4, "继续", "c2"), delta("text", "后续回答")))
        val messages = transcript.messages()
        assertEquals(4, messages.size)
        assertTrue(messages[1].interrupted)
        assertEquals(1, messages[1].toolCalls.size)
        assertEquals("检查中", messages[1].thinking)
        assertEquals("部分回答", messages[1].content)
        assertEquals("后续回答", messages.last().content)
    }
}
