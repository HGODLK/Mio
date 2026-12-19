package com.deskone.notification

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ErrorCategory
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundTaskTrackerTest {
    @Test fun childGatesNotifyParentOnce() {
        val tracker = BackgroundTaskTracker()
        val threads = listOf(thread("p"))
        val child = com.deskone.state.SubagentItem(
            "agent", "lane",
            pendingApprovals = listOf(SafetyGateState("g", "c", "write", "", "", null)),
            pendingQuestions = listOf(QuestionGateState("q", "session", "继续吗")),
        )
        val children = mapOf("p" to com.deskone.state.ThreadSubagentState(listOf(child)))
        tracker.update(threads, setOf("p"), true)
        val signals = tracker.update(threads, setOf("p"), false, children)
        assertEquals(listOf(BackgroundSignalKind.APPROVAL, BackgroundSignalKind.QUESTION), signals.map { it.kind })
        assertTrue(signals.all { it.threadId == "p" })
        assertTrue(tracker.update(threads, setOf("p"), false, children).isEmpty())
    }

    private fun user(id: String = "u1", state: SendState = SendState.SENT) =
        ChatMessage(id, MessageRole.USER, content = "问题", sendState = state)

    private fun assistant(
        id: String = "a1",
        error: String? = null,
        gate: SafetyGateState? = null,
        question: QuestionGateState? = null,
        interrupted: Boolean = false,
    ) = ChatMessage(
        id = id,
        role = MessageRole.ASSISTANT,
        content = if (error == null && gate == null && question == null) "完成" else "",
        error = error,
        safetyGate = gate,
        questionGate = question,
        interrupted = interrupted,
    )

    private fun thread(id: String, vararg messages: ChatMessage, archived: Boolean = false) =
        ChatThread(id = id, projectId = "project", title = "标题", messages = messages.toList(), archived = archived)

    @Test fun retryIsBoundToLatestFailedUserMessage() {
        val earlier = user("old", SendState.FAILED)
        assertEquals("old", thread("t", earlier).retryMessageId())
        assertEquals(null, thread("t", earlier, user("new")).retryMessageId())
        assertEquals(null, thread("t", user("unknown", SendState.UNKNOWN)).retryMessageId())
    }

    @Test fun foregroundCompletionIsSilentAndBackgroundCompletionNotifiesOnce() {
        val tracker = BackgroundTaskTracker()
        val done = thread("t1", user(), assistant())
        assertTrue(tracker.update(listOf(done), setOf("t1"), foreground = true).isEmpty())
        val signals = tracker.update(listOf(done), emptySet(), foreground = false)
        assertEquals(1, signals.size)
        assertEquals(BackgroundSignalKind.COMPLETED, signals.single().kind)
        assertEquals("t1", signals.single().threadId)
        assertTrue(tracker.update(listOf(done), emptySet(), foreground = false).isEmpty())
    }

    @Test fun backgroundFailureCarriesCategoryAndRetryAvailability() {
        val tracker = BackgroundTaskTracker()
        val failed = thread("t2", user(state = SendState.FAILED), assistant(error = "网络连接失败：timeout"))
        tracker.update(listOf(failed), setOf("t2"), foreground = true)
        val signal = tracker.update(listOf(failed), emptySet(), foreground = false).single()
        assertEquals(BackgroundSignalKind.FAILED, signal.kind)
        assertEquals(ErrorCategory.NETWORK, signal.errorCategory)
        assertTrue(signal.quickRetryAvailable)
    }

    @Test fun interruptedTurnDoesNotReportCompleted() {
        val tracker = BackgroundTaskTracker()
        val interrupted = thread("t3", user(), assistant(interrupted = true))
        tracker.update(listOf(interrupted), setOf("t3"), foreground = true)
        assertTrue(tracker.update(listOf(interrupted), emptySet(), foreground = false).isEmpty())
    }

    @Test fun pendingApprovalNotifiesOnceAndResetsAfterForegroundOrSettle() {
        val tracker = BackgroundTaskTracker()
        val gate = SafetyGateState("g1", "call-1", "write", "/root/secret.txt", "需要确认", null)
        val pending = thread("t4", user(), assistant(gate = gate))
        assertTrue(tracker.update(listOf(pending), setOf("t4"), foreground = true).isEmpty())
        val first = tracker.update(listOf(pending), setOf("t4"), foreground = false)
        assertEquals(listOf(BackgroundSignalKind.APPROVAL), first.map { it.kind })
        assertEquals("t4", first.single().threadId)
        assertTrue(tracker.update(listOf(pending), setOf("t4"), foreground = false).isEmpty())
        // 回到前台再切后台，仍在等待的授权重新提醒一次。
        assertTrue(tracker.update(listOf(pending), setOf("t4"), foreground = true).isEmpty())
        assertEquals(1, tracker.update(listOf(pending), setOf("t4"), foreground = false).size)
        // 处理完成后不再提醒。
        val settled = thread("t4", user(), assistant(gate = gate.copy(status = GateStatus.APPROVED)))
        assertTrue(tracker.update(listOf(settled), setOf("t4"), foreground = true).isEmpty())
        assertTrue(tracker.update(listOf(settled), setOf("t4"), foreground = false).isEmpty())
    }

    @Test fun pendingQuestionNotifiesAndArchivedThreadsAreIgnored() {
        val tracker = BackgroundTaskTracker()
        val question = QuestionGateState("q1", "session", "继续吗")
        val pending = thread("t5", user(), assistant(question = question))
        tracker.update(listOf(pending), setOf("t5"), foreground = true)
        val signal = tracker.update(listOf(pending), setOf("t5"), foreground = false).single()
        assertEquals(BackgroundSignalKind.QUESTION, signal.kind)

        val archivedTracker = BackgroundTaskTracker()
        val archived = thread("t6", user(), assistant(gate = SafetyGateState("g6", "c", "write", "", "", null)), archived = true)
        archivedTracker.update(listOf(archived), emptySet(), foreground = true)
        assertTrue(archivedTracker.update(listOf(archived), emptySet(), foreground = false).isEmpty())
    }
}