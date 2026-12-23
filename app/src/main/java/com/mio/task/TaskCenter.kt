package com.mio.task

import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.core.model.MessageRole
import com.mio.core.model.Project
import com.mio.state.Delivery
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** 任务中心需要的会话能力。所有动作都落在记录绑定的那个会话和 Agent 上。 */
internal interface TaskHost : CheckHost {
    val changes: Flow<Unit>
    fun project(id: String): Project?
    fun thread(id: String): ChatThread?
    fun running(thread: String): Boolean
    /** 占用该工作区的普通对话名称。 */
    fun occupant(project: String, except: String?): String?
    fun delivery(thread: String, id: String): Delivery?
    /** 不能在此会话继续的原因；为空表示可以。 */
    fun unavailable(project: String, thread: String?, backend: AgentBackend): String?
    /** 唤起运行环境并等待就绪；失败时抛出可读原因。 */
    suspend fun ready()
    suspend fun createThread(run: TaskRun, plan: TaskPlan?): String
    /** 返回发送编号；没有受理时抛出原因。 */
    suspend fun submit(thread: String, text: String, model: String?): String
    fun stop(thread: String)
    fun notify(run: TaskRun)
    val stopped: Boolean
}

/** 执行、检查、续跑和排队。界面只读取 [store]，每次操作都以运行编号为准。 */
class TaskCenter internal constructor(
    private val scope: CoroutineScope,
    internal val store: TaskStore,
    private val host: TaskHost,
    private val settle: Long = 1500,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val timers = ConcurrentHashMap<String, Job>()
    /** 已确认送达的发送编号。长会话会裁剪旧消息，之后查不到不代表没有送达。 */
    private val sent = ConcurrentHashMap.newKeySet<String>()

    fun start() {
        scope.launch { host.changes.collect { observe() } }
    }

    /** 由输入框直接发送的任务：消息已受理，这里开始跟踪。 */
    internal fun track(run: TaskRun, delivery: String) {
        val at = now()
        store.put(run.copy(state = RunState.RUNNING, startedAt = at, roundAt = at, delivery = delivery).log("已发送给 ${run.backend.label}"))
        arm(run.id)
        // 与发送并行采集旧文件指纹；采集期间不会进入检查。
        work(run.id) {
            val marks = baselineBefore(baseline(run.project, run.goal), at)
            store.update(run.id) { it.copy(baseline = marks) }
        }
    }

    internal suspend fun baseline(project: String, goal: TaskGoal?): Map<String, String> {
        val target = host.project(project) ?: return emptyMap()
        return goal?.checks.orEmpty().filter { it.kind == CheckKind.FILE }
            .fold(emptyMap()) { all, check -> all + runCatching { host.files(target, check.path) }.getOrDefault(emptyMap()) }
    }

    /** 登记并在工作区空闲时启动；同一计划同一时间只会登记一次。 */
    internal fun enqueue(run: TaskRun): Boolean {
        if (host.stopped || !store.claim(run.copy(state = RunState.QUEUED).log("已登记"))) return false
        pump()
        return true
    }

    internal fun record(run: TaskRun) {
        if (store.claim(run)) host.notify(run)
    }

    /** 手动补跑或重试计划任务：新建一次独立运行，不改动原记录。 */
    fun again(id: String) {
        val old = store.run(id) ?: return
        enqueue(TaskRun(old.project, store.plan(old.plan.orEmpty())?.thread, old.backend, old.title, old.prompt, old.goal,
            old.plan, null, old.readOnly))
    }

    /** 处理后继续：未发送的重新排队，其余重新检查。 */
    fun resume(id: String) {
        val run = store.run(id) ?: return
        if (run.state.active) return
        if (run.delivery == null) {
            store.update(id) { it.copy(state = RunState.QUEUED, reason = "", endedAt = null).log("手动继续") }
            pump()
        } else recheck(id)
    }

    fun recheck(id: String) {
        val run = store.run(id) ?: return
        if (run.state == RunState.CHECKING || run.state == RunState.RUNNING || run.goal == null) return
        // 手动重验给出新的检查时限，修复次数不清零。
        store.update(id) { it.copy(endedAt = null, startedAt = now(), reason = "").log("手动重新检查") }
        arm(id)
        check(id, allowFix = false)
    }

    fun repair(id: String) {
        val run = store.run(id) ?: return
        if (run.state.active || run.goal == null) return
        store.update(id) { it.copy(endedAt = null, startedAt = now(), reason = "") }
        arm(id)
        work(id) { submitFix(id) }
    }

    fun confirm(id: String, check: String, passed: Boolean) {
        val run = store.run(id)?.takeIf { it.state == RunState.CONFIRM } ?: return
        val goal = run.goal ?: return
        val results = run.results.map {
            if (it.check == check) it.copy(status = if (passed) CheckStatus.PASSED else CheckStatus.FAILED,
                detail = if (passed) "已人工确认" else "人工确认未通过") else it
        }
        store.update(id) { it.copy(results = results).log(if (passed) "人工确认通过" else "人工确认未通过") }
        when (goal.verdict(results)) {
            CheckStatus.PASSED -> finish(id, RunState.PASSED)
            CheckStatus.WAITING -> Unit
            else -> finish(id, RunState.FAILED, "人工确认未通过")
        }
    }

    fun stop(id: String) {
        val run = store.run(id) ?: return
        if (run.state.ended) return
        finish(id, RunState.STOPPED, "已由你停止", notify = false)
        jobs.remove(id)?.cancel()
        run.thread?.takeIf { run.delivery != null && host.running(it) }?.let(host::stop)
    }

    fun remove(id: String) {
        if (store.run(id)?.state?.active != true) store.edit { book -> book.copy(runs = book.runs.filterNot { it.id == id }) }
    }

    /** 主动退出：停下检查与计时，不改动会话；重开后由用户核对。 */
    fun suspendAll() {
        jobs.values.forEach { it.cancel() }; jobs.clear()
        timers.values.forEach { it.cancel() }; timers.clear()
        store.edit { book -> book.copy(runs = book.runs.map {
            if (it.state.active) it.copy(state = if (it.delivery == null) RunState.BLOCKED else RunState.UNKNOWN, reason = "Mio 已退出").log("Mio 已退出") else it
        }) }
        store.flush()
    }

    /** 会话有变化时推进各自的运行；同一运行同时只有一个后续动作。 */
    fun observe() {
        for (run in store.state.value.runs) {
            if (run.state == RunState.UNKNOWN) reconcile(run)
            if (run.state != RunState.RUNNING || jobs[run.id]?.isActive == true) continue
            if (turnOf(run) != Turn.WORKING) work(run.id) { settleTurn(run.id) }
        }
        pump()
    }

    /** 仅当会话仍在执行这次运行发出的那条消息时恢复跟踪；用户后来的新对话不会唤醒旧任务。 */
    private fun reconcile(run: TaskRun) {
        val thread = run.thread ?: return
        val delivery = run.delivery ?: return
        val last = host.thread(thread)?.messages?.lastOrNull { it.role == MessageRole.USER } ?: return
        if (host.running(thread) && (last.clientMessageId == delivery || last.id == "u:$delivery")) {
            sent += delivery
            store.update(run.id) { it.copy(state = RunState.RUNNING, reason = "").log("会话仍在运行，恢复跟踪") }
            arm(run.id)
        }
    }

    internal enum class Turn { WORKING, DONE, INTERRUPTED, FAILED, UNSENT, UNKNOWN }

    private fun turnOf(run: TaskRun): Turn {
        val id = run.thread ?: return Turn.UNSENT
        val thread = host.thread(id) ?: return Turn.UNSENT
        val delivery = run.delivery ?: return Turn.WORKING
        val state = host.delivery(id, delivery)
        if (state == Delivery.SENT) sent += delivery
        return when (state ?: Delivery.SENT.takeIf { delivery in sent }) {
            Delivery.QUEUED, Delivery.SENDING -> Turn.WORKING
            Delivery.FAILED -> Turn.UNSENT
            Delivery.UNKNOWN -> Turn.UNKNOWN
            null -> Turn.UNSENT
            Delivery.SENT -> {
                val last = thread.messages.lastOrNull()
                when {
                    host.running(id) -> Turn.WORKING
                    last?.interrupted == true -> Turn.INTERRUPTED
                    last?.error != null -> Turn.FAILED
                    last?.role == MessageRole.USER -> Turn.UNKNOWN
                    else -> Turn.DONE
                }
            }
        }
    }

    private suspend fun settleTurn(id: String) {
        // 回合收尾与下一次推送之间会有短暂空档，稳定后再下结论。
        delay(settle)
        val run = store.run(id)?.takeIf { it.state == RunState.RUNNING } ?: return
        when (turnOf(run)) {
            Turn.WORKING -> Unit
            Turn.DONE -> if (run.goal == null) finish(id, RunState.FINISHED) else verify(id, allowFix = true)
            Turn.INTERRUPTED -> finish(id, RunState.STOPPED, "回合被停止", notify = false)
            Turn.FAILED -> finish(id, RunState.BLOCKED, host.thread(run.thread.orEmpty())?.messages?.lastOrNull()?.error?.take(300) ?: "Agent 出错")
            Turn.UNSENT -> finish(id, RunState.BLOCKED, "消息没有送达，会话中可编辑后重发")
            Turn.UNKNOWN -> finish(id, RunState.UNKNOWN, "无法确认回合结果")
        }
    }

    private fun check(id: String, allowFix: Boolean) = work(id) { verify(id, allowFix) }

    private suspend fun verify(id: String, allowFix: Boolean) {
        val run = store.run(id) ?: return
        val goal = run.goal ?: return
        val project = host.project(run.project) ?: return finish(id, RunState.BLOCKED, "工作区不可用")
        store.update(id) { it.copy(state = RunState.CHECKING, results = emptyList()).log("开始检查") }
        val results = runChecks(host, project, run, goal, { (store.run(id)?.deadline ?: 0) - now() }) { result ->
            val label = goal.checks.find { it.id == result.check }?.summary.orEmpty().take(80)
            store.update(id) { it.copy(results = it.results + result).log("$label：${result.detail}") }
        }
        if (store.run(id)?.state != RunState.CHECKING) return
        when (goal.verdict(results)) {
            CheckStatus.PASSED -> finish(id, RunState.PASSED)
            CheckStatus.WAITING -> { store.update(id) { it.copy(state = RunState.CONFIRM) }?.let(host::notify) }
            else -> {
                val latest = store.run(id) ?: return
                when {
                    !allowFix || !goal.autoFix -> finish(id, RunState.FAILED, "条件未满足")
                    latest.fixes >= goal.maxFixes -> finish(id, RunState.BLOCKED, "已自动修复 ${latest.fixes} 次仍未达标")
                    else -> submitFix(id)
                }
            }
        }
    }

    private suspend fun submitFix(id: String) {
        val run = store.run(id) ?: return
        val goal = run.goal ?: return
        val thread = run.thread ?: return finish(id, RunState.BLOCKED, "会话不可用")
        host.unavailable(run.project, thread, run.backend)?.let { return finish(id, RunState.BLOCKED, it) }
        val marks = baseline(run.project, goal)
        val at = now()
        try {
            val delivery = host.submit(thread, fixPrompt(goal, run.results), null)
            store.update(id) { it.copy(state = RunState.RUNNING, fixes = it.fixes + 1, delivery = delivery, baseline = marks, roundAt = at)
                .log("第 ${it.fixes + 1} 次修复，已送回原会话") }
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { finish(id, RunState.BLOCKED, error.message ?: "修复请求没有发送") }
    }

    /** 可能写入同一工作区的运行逐个执行；只读任务可并行。 */
    fun pump() {
        if (host.stopped) return
        val runs = store.state.value.runs
        for (run in runs.filter { it.state == RunState.QUEUED }.sortedBy { it.createdAt }) {
            if (jobs[run.id]?.isActive == true) continue
            // 绑定的会话正忙时必须等待；其余占用只影响会写入的任务。
            val holder = run.thread?.takeIf(host::running)?.let { host.thread(it)?.title ?: "当前会话" }
                ?: if (run.readOnly) null else occupant(run)
            if (holder != null) {
                val reason = "等待「$holder」结束"
                if (run.reason != reason) store.update(run.id) { it.copy(reason = reason) }
                continue
            }
            launchRun(run.id)
        }
    }

    private fun occupant(run: TaskRun): String? =
        store.state.value.runs.firstOrNull { other ->
            other.id != run.id && other.project == run.project && !other.readOnly &&
                (other.state == RunState.RUNNING || other.state == RunState.CHECKING ||
                    other.state == RunState.QUEUED && jobs[other.id]?.isActive == true)
        }?.title ?: host.occupant(run.project, run.thread)

    private fun launchRun(id: String) = work(id) {
        try {
            host.ready()
            val run = store.run(id)?.takeIf { it.state == RunState.QUEUED } ?: return@work
            val plan = run.plan?.let(store::plan)
            host.unavailable(run.project, run.thread, run.backend)?.let { return@work finish(id, RunState.BLOCKED, it) }
            val marks = baseline(run.project, run.goal)
            val thread = run.thread ?: host.createThread(run, plan)
            val at = now()
            store.update(id) { it.copy(thread = thread, baseline = marks, roundAt = at) }
            val delivery = host.submit(thread, run.prompt, plan?.model.takeIf { run.thread == null })
            store.update(id) { it.copy(state = RunState.RUNNING, reason = "", startedAt = at, delivery = delivery).log("已发送给 ${it.backend.label}") }
            arm(id)
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { finish(id, RunState.BLOCKED, error.message ?: "无法启动任务") }
    }

    private fun work(id: String, block: suspend () -> Unit) {
        if (jobs[id]?.isActive == true) return
        lateinit var job: Job
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try { block() } finally { jobs.remove(id, job) }
            // 收尾期间到达的变化再核对一次。
            observe()
        }
        jobs[id] = job
        job.start()
    }

    private fun arm(id: String) {
        timers.remove(id)?.cancel()
        val deadline = store.run(id)?.deadline ?: return
        timers[id] = scope.launch {
            delay((deadline - now()).coerceAtLeast(0))
            val run = store.run(id) ?: return@launch
            if (!run.state.active) return@launch
            finish(id, RunState.TIMEOUT, "超过 ${run.goal?.minutes} 分钟总时限")
            jobs.remove(id)?.cancel()
            run.thread?.takeIf(host::running)?.let(host::stop)
        }
    }

    private fun finish(id: String, state: RunState, reason: String = "", notify: Boolean = true) {
        val run = store.update(id) {
            it.copy(state = state, reason = reason, endedAt = if (state.ended || state == RunState.FAILED) now() else null)
                .log(state.label + if (reason.isEmpty()) "" else "：$reason")
        } ?: return
        if (state != RunState.TIMEOUT) timers.remove(id)?.cancel()
        if (notify) host.notify(run)
    }

    private fun TaskRun.log(text: String) = copy(events = (events + TaskEvent(now(), text)).takeLast(80))
}
