package com.mio.task

import com.mio.core.model.*
import com.mio.state.Delivery
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskCenterTest {
    private class Host : TaskHost {
        override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val threads = mutableMapOf("t" to ChatThread("t", "p", "会话", backend = AgentBackend.CODEX))
        val busy = mutableSetOf<String>()
        val deliveries = mutableMapOf<String, Delivery?>()
        val sent = mutableListOf<Pair<String, String>>()
        val stops = mutableListOf<String>()
        val notes = mutableListOf<RunState>()
        val exits = ArrayDeque<CommandResult>()
        var commands = 0
        var found = mapOf<String, String>()
        var block: String? = null
        var other: String? = null
        var hang = false
        override var stopped = false
        override fun project(id: String) = Project(id, id, id, guestPath = "/root/$id")
        override fun thread(id: String) = threads[id]
        override fun running(thread: String) = thread in busy
        override fun occupant(project: String, except: String?) = other
        override fun delivery(thread: String, id: String) = deliveries[id]
        override fun unavailable(project: String, thread: String?, backend: AgentBackend) = block
        override suspend fun ready() {}
        override suspend fun createThread(run: TaskRun, plan: TaskPlan?) = "n${threads.size}".also { threads[it] = ChatThread(it, run.project, run.title, backend = run.backend) }
        override suspend fun submit(thread: String, text: String, model: String?): String {
            sent += thread to text
            busy += thread
            return "d${sent.size}".also { deliveries[it] = Delivery.SENT; ask(thread, it) }
        }
        fun ask(thread: String, id: String) { threads[thread] = threads.getValue(thread).let { it.copy(messages = it.messages + ChatMessage("u:$id", MessageRole.USER, "问", clientMessageId = id)) } }
        fun answer(thread: String, error: String? = null, interrupted: Boolean = false) {
            busy -= thread
            threads[thread] = threads.getValue(thread).let { it.copy(messages = it.messages + ChatMessage("a${it.messages.size}", MessageRole.ASSISTANT, "答", error = error, interrupted = interrupted)) }
            changes.tryEmit(Unit)
        }
        override fun stop(thread: String) { stops += thread; busy -= thread }
        override fun notify(run: TaskRun) { notes += run.state }
        override suspend fun exec(project: Project, command: String, directory: String, timeoutMs: Long): CommandResult {
            commands++
            if (hang) kotlinx.coroutines.awaitCancellation()
            return exits.removeFirstOrNull() ?: CommandResult(0, "ok", 5)
        }
        override suspend fun files(project: Project, pattern: String) = found
    }

    private fun check(test: suspend TestScope.(Host, TaskCenter) -> Unit) = runTest {
        val host = Host()
        val center = TaskCenter(backgroundScope, TaskStore(File(Files.createTempDirectory("tasks").toFile(), "t.json")), host, now = { 1_000_000 + testScheduler.currentTime })
        center.start(); runCurrent()
        test(host, center)
    }

    private val build = TaskCheck(CheckKind.BUILD, "make", id = "build")
    private fun manual(goal: TaskGoal?) = TaskRun("p", "t", AgentBackend.CODEX, "任务", "做事", goal)
    private fun Host.begin(center: TaskCenter, run: TaskRun) { deliveries["m"] = Delivery.SENT; ask("t", "m"); busy += "t"; center.track(run, "m") }
    private fun TestScope.settle() { advanceTimeBy(2_000); runCurrent() }

    @Test fun 回合结束且条件满足才算达标() = check { host, center ->
        val run = manual(TaskGoal(listOf(build)))
        host.begin(center, run); runCurrent(); settle()
        assertEquals(RunState.RUNNING, center.store.run(run.id)?.state)
        assertEquals(0, host.commands)
        host.answer("t"); settle()
        assertEquals(RunState.PASSED, center.store.run(run.id)?.state)
        assertEquals(listOf(RunState.PASSED), host.notes)
    }

    @Test fun 失败后在原会话修复且到上限转为需处理() = check { host, center ->
        repeat(3) { host.exits += CommandResult(1, "编译错误", 5) }
        val run = manual(TaskGoal(listOf(build), autoFix = true, maxFixes = 2))
        host.begin(center, run); host.answer("t"); settle()
        assertEquals("t", host.sent.single().first)
        assertTrue(host.sent.single().second.contains("编译错误"))
        host.answer("t"); settle(); host.answer("t"); settle()
        assertEquals(2, host.sent.size)
        assertEquals(RunState.BLOCKED, center.store.run(run.id)?.state)
    }

    @Test fun 停止后不再检查也不续跑() = check { host, center ->
        host.exits += CommandResult(1, "", 5)
        val run = manual(TaskGoal(listOf(build), autoFix = true))
        host.begin(center, run); runCurrent()
        center.stop(run.id); host.answer("t"); settle()
        assertEquals(RunState.STOPPED, center.store.run(run.id)?.state)
        assertEquals(listOf("t"), host.stops)
        assertEquals(0, host.commands)
        assertTrue(host.sent.isEmpty())
    }

    @Test fun 中断出错和未送达都不算完成() = check { host, center ->
        val a = manual(TaskGoal(listOf(build))); host.begin(center, a); host.answer("t", interrupted = true); settle()
        assertEquals(RunState.STOPPED, center.store.run(a.id)?.state)
        val b = manual(TaskGoal(listOf(build))); host.begin(center, b); host.answer("t", error = "网络错误"); settle()
        assertEquals(RunState.BLOCKED, center.store.run(b.id)?.state)
        val c = manual(TaskGoal(listOf(build))); host.deliveries["x"] = Delivery.FAILED; center.track(c, "x"); settle()
        assertEquals(RunState.BLOCKED, center.store.run(c.id)?.state)
        assertEquals(0, host.commands)
    }

    @Test fun 已送达的旧消息被裁剪后仍能判断完成() = check { host, center ->
        val run = manual(TaskGoal(listOf(build)))
        host.begin(center, run); runCurrent()
        host.deliveries["m"] = null
        host.answer("t"); settle()
        assertEquals(RunState.PASSED, center.store.run(run.id)?.state)
    }

    @Test fun 超时会停止检查和回合() = check { host, center ->
        host.hang = true
        val run = manual(TaskGoal(listOf(build), minutes = 1))
        host.begin(center, run); host.answer("t"); settle()
        assertEquals(RunState.CHECKING, center.store.run(run.id)?.state)
        advanceTimeBy(61_000); runCurrent()
        assertEquals(RunState.TIMEOUT, center.store.run(run.id)?.state)
        assertEquals(1, host.commands)
    }

    @Test fun 人工确认由用户决定() = check { host, center ->
        val ask = TaskCheck(CheckKind.CONFIRM, note = "界面正常", id = "ask")
        val run = manual(TaskGoal(listOf(ask, build)))
        host.begin(center, run); host.answer("t"); settle()
        assertEquals(RunState.CONFIRM, center.store.run(run.id)?.state)
        center.confirm(run.id, "ask", true)
        assertEquals(RunState.PASSED, center.store.run(run.id)?.state)
    }

    @Test fun 同一工作区排队而只读并行() = check { host, center ->
        fun plan(name: String, readOnly: Boolean = false) = TaskRun("p", null, AgentBackend.CODEX, name, name, readOnly = readOnly)
        val a = plan("甲"); val b = plan("乙"); val c = plan("丙", true)
        center.enqueue(a); center.enqueue(b); center.enqueue(c); runCurrent()
        assertEquals(listOf("甲", "丙"), host.sent.map { it.second })
        assertTrue(center.store.run(b.id)!!.reason.contains("甲"))
        host.answer(center.store.run(a.id)!!.thread!!); settle()
        assertEquals(RunState.FINISHED, center.store.run(a.id)?.state)
        assertEquals(listOf("甲", "丙", "乙"), host.sent.map { it.second })
    }

    @Test fun 会话不可用时不发送() = check { host, center ->
        host.block = "当前使用 Claude Code"
        val run = TaskRun("p", null, AgentBackend.CODEX, "计划", "做事")
        center.enqueue(run); runCurrent()
        assertEquals(RunState.BLOCKED, center.store.run(run.id)?.state)
        assertTrue(host.sent.isEmpty())
        host.block = null; center.resume(run.id); runCurrent()
        assertEquals(1, host.sent.size)
    }

    @Test fun 退出后待确认且新对话不会唤醒旧任务() = check { host, center ->
        val run = manual(TaskGoal(listOf(build)))
        host.begin(center, run); runCurrent()
        host.stopped = true; center.suspendAll()
        assertEquals(RunState.UNKNOWN, center.store.run(run.id)?.state)
        host.stopped = false
        host.ask("t", "later"); host.answer("t"); host.ask("t", "later2"); host.busy += "t"; host.changes.tryEmit(Unit); settle()
        assertEquals(RunState.UNKNOWN, center.store.run(run.id)?.state)
        assertEquals(0, host.commands)
    }

    @Test fun 只认本轮的新产物() {
        val run = manual(null).copy(baseline = mapOf("a.apk" to "10:5"))
        assertFalse(isFresh(run, "a.apk", "10:5"))
        assertTrue(isFresh(run, "a.apk", "10:6"))
        assertTrue(isFresh(run, "b.apk", "3:1"))
        assertFalse(isFresh(run, "c.apk", "0:9"))
        assertEquals(setOf("old"), baselineBefore(mapOf("old" to "1:5", "new" to "1:9"), 8).keys)
    }

    @Test fun 没有真正执行的测试不算通过() {
        assertTrue(testsSkipped("> Task :app:testDebugUnitTest UP-TO-DATE\nBUILD SUCCESSFUL"))
        assertTrue(testsSkipped("collected 0 items"))
        assertFalse(testsSkipped("> Task :lib:test UP-TO-DATE\n> Task :app:testDebugUnitTest\nBUILD SUCCESSFUL"))
        assertFalse(testsSkipped("120 passed"))
    }

    @Test fun 条件组合结论() {
        val goal = TaskGoal(listOf(build, TaskCheck(CheckKind.FILE, path = "x", id = "file")))
        fun r(a: CheckStatus, b: CheckStatus) = listOf(CheckResult("build", a), CheckResult("file", b))
        assertEquals(CheckStatus.FAILED, goal.verdict(r(CheckStatus.PASSED, CheckStatus.FAILED)))
        assertEquals(CheckStatus.PASSED, goal.copy(all = false).verdict(r(CheckStatus.FAILED, CheckStatus.PASSED)))
        assertEquals(CheckStatus.WAITING, goal.verdict(r(CheckStatus.PASSED, CheckStatus.WAITING)))
        assertEquals(CheckStatus.WAITING, goal.verdict(emptyList()))
    }

    @Test fun 任务列表不重复列出被跟踪的会话() {
        val chat = ChatThread("t", "p", "会话", listOf(ChatMessage("a", MessageRole.ASSISTANT, "答")), backend = AgentBackend.CODEX)
        val rows = taskItems(listOf(manual(null)), listOf(chat, chat.copy(id = "o")), emptySet())
        assertEquals(setOf("chat-o"), rows.map { it.key }.filter { it.startsWith("chat") }.toSet())
        assertEquals(TaskSection.ACTIVE, rows.first { it.run != null }.section)
    }
}
