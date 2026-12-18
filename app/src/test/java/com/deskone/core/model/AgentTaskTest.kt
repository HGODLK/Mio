package com.deskone.core.model

import org.junit.Assert.*
import org.junit.Test

class AgentTaskTest {
    private val reply = ChatMessage("m1", MessageRole.ASSISTANT, content = "完成")
    private val thread = ChatThread("t", "project", "title", listOf(reply))

    @Test fun onlyLiveThreadsCanOfferActions() {
        val gate = SafetyGateState("approval", "tool", "write", "a", "", null)
        val pending = thread.copy(messages = listOf(reply.copy(safetyGate = gate)))
        assertEquals(TaskPhase.APPROVAL, AgentTask.of(pending, true).phase)
        assertEquals(gate, AgentTask.of(pending, true).gate)
        assertEquals(TaskPhase.UNKNOWN, AgentTask.of(pending, false).phase)
        assertNull(AgentTask.of(pending, false).gate)
    }

    @Test fun distinguishesWaitingAndFinishedTasks() {
        val question = QuestionGateState("q", "s", "继续吗")
        assertEquals(TaskPhase.QUESTION, AgentTask.of(thread.copy(messages = listOf(reply.copy(questionGate = question))), true).phase)
        assertEquals(TaskPhase.DONE, AgentTask.of(thread, false).phase)
        assertEquals(TaskPhase.RUNNING, AgentTask.of(thread, true).phase)
        assertEquals(TaskPhase.FAILED, AgentTask.of(thread.copy(messages = listOf(reply.copy(error = "停止"))), false).phase)
    }
}
