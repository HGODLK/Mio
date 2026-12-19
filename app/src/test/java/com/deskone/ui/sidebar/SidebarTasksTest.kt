package com.deskone.ui.sidebar

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.Project
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.TaskPhase
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 侧栏 Agent 任务分组：按工作区/会话分组，待授权优先，进度文案与运行中过滤。 */
class SidebarTasksTest {
    private val projects = listOf(
        Project("p1", "工作区一", "/root/workspaces/p1", guestPath = "/root/workspaces/p1"),
        Project("p2", "工作区二", "/root/workspaces/p2", guestPath = "/root/workspaces/p2"),
    )
    private val reply = ChatMessage("m1", MessageRole.ASSISTANT, content = "完成")

    private fun gate(id: String = "g1") =
        SafetyGateState(id, "call", "bash", "/root/workspace/a", "写入前确认", null, GateStatus.PENDING)

    private fun question(id: String = "q1") =
        QuestionGateState(id, "session", "要继续吗？", status = GateStatus.PENDING)

    @Test fun pendingApprovalAndQuestionSortBeforeRunning() {
        val approval = ChatThread(
            "t-approval", "p2", "待授权", listOf(reply.copy(safetyGate = gate())), updatedAt = 10,
        )
        val questionThread = ChatThread(
            "t-question", "p1", "待回答", listOf(reply.copy(questionGate = question())), updatedAt = 20,
        )
        val running = ChatThread("t-running", "p1", "运行中", listOf(reply), updatedAt = 30)
        val done = ChatThread("t-done", "p2", "已完成", listOf(reply), updatedAt = 40)
        val archived = ChatThread("t-archived", "p1", "已归档", listOf(reply), updatedAt = 50, archived = true)
        val threads = listOf(approval, questionThread, running, done, archived)
        val active = setOf(approval.id, questionThread.id, running.id)

        val groups = groupSidebarTasks(threads, projects, active)
        // p2 有最高优先级的待授权；p1 的待回答次之；归档任务不参与。
        assertEquals(listOf("p2", "p1"), groups.map { it.projectId })
        assertEquals(listOf("t-approval", "t-done"), groups[0].tasks.map { it.thread.id })
        assertEquals(listOf("t-question", "t-running"), groups[1].tasks.map { it.thread.id })
        assertTrue(groups[0].tasks.first().task.phase == TaskPhase.APPROVAL)
        assertTrue(groups[1].tasks.first().task.phase == TaskPhase.QUESTION)
    }

    @Test fun onlyRunningFilterAndWorkspaceGrouping() {
        val run = ChatThread("run", "p1", "运行", listOf(reply), updatedAt = 1)
        val gateThread = ChatThread(
            "gate", "p2", "授权", listOf(reply.copy(safetyGate = gate())), updatedAt = 1,
        )
        val done = ChatThread("done", "p1", "完成", listOf(reply), updatedAt = 99)
        val groups = groupSidebarTasks(
            threads = listOf(run, gateThread, done),
            projects = projects,
            running = setOf(run.id, gateThread.id),
            includeOnlyRunning = true,
        )
        assertEquals(listOf("p2", "p1"), groups.map { it.projectId })
        assertEquals(listOf("gate"), groups[0].tasks.map { it.thread.id })
        assertEquals(listOf("run"), groups[1].tasks.map { it.thread.id })
        assertTrue(groups.none { group -> group.tasks.any { it.thread.id == done.id } })
    }

    @Test fun unknownProjectAndEmptyInputAreHandled() {
        val orphan = ChatThread("orphan", "missing", "孤立", listOf(reply), updatedAt = 1)
        val groups = groupSidebarTasks(listOf(orphan), projects, emptySet())
        assertEquals("工作区不可用", groups.single().title)
        assertTrue(groupSidebarTasks(emptyList(), projects, emptySet()).isEmpty())
    }

    @Test fun progressTextShowsRunningToolAndPhaseLabels() {
        val tool = ToolCallState("call", "bash", "{}", ToolCallStatus.RUNNING, "echo hi")
        val running = SidebarTask(
            ChatThread("t1", "p1", "运行", listOf(reply.copy(toolCalls = listOf(tool))), updatedAt = 1),
            com.deskone.core.model.AgentTask.of(
                ChatThread("t1", "p1", "运行", listOf(reply.copy(toolCalls = listOf(tool))), updatedAt = 1),
                running = true,
            ),
        )
        assertEquals("运行中 · bash", sidebarTaskProgressText(running))

        val approvalThread = ChatThread("t2", "p1", "授权", listOf(reply.copy(safetyGate = gate())), updatedAt = 1)
        val approval = SidebarTask(approvalThread, com.deskone.core.model.AgentTask.of(approvalThread, true))
        assertEquals("等待授权", sidebarTaskProgressText(approval))

        val doneThread = ChatThread("t3", "p1", "完成", listOf(reply), updatedAt = 1)
        val done = SidebarTask(doneThread, com.deskone.core.model.AgentTask.of(doneThread, false))
        assertEquals("已完成", sidebarTaskProgressText(done))
    }

    @Test fun priorityOrderMatchesAttentionFirstRule() {
        assertEquals(
            listOf(
                TaskPhase.APPROVAL,
                TaskPhase.QUESTION,
                TaskPhase.RUNNING,
                TaskPhase.UNKNOWN,
                TaskPhase.FAILED,
                TaskPhase.DONE,
                TaskPhase.IDLE,
            ),
            TaskPhase.entries.sortedBy(::sidebarTaskPriority),
        )
    }
}