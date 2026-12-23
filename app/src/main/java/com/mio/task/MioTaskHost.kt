package com.mio.task

import android.content.Context
import com.mio.MainActivity
import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.core.model.Project
import com.mio.data.workspace.WorkspaceRepository
import com.mio.engine.EngineHost
import com.mio.engine.runtime.AgentHostService
import com.mio.notification.TaskNotifications
import com.mio.state.AgentChatController
import com.mio.state.Delivery
import com.mio.state.ThreadRepository
import com.mio.state.deliveryOf
import com.mio.state.exit.ExitMarker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 把任务中心接到真实会话、容器和通知上。 */
internal class MioTaskHost(
    private val context: Context,
    private val threads: ThreadRepository,
    private val agent: AgentChatController,
    private val engine: EngineHost,
    private val active: () -> AgentBackend,
    private val wake: () -> Unit,
    private val toast: (String) -> Unit,
    workspaces: WorkspaceRepository,
) : TaskHost {
    private val guest = GuestCommand(context, workspaces)

    override val changes: Flow<Unit> =
        combine(threads.threads, agent.runningThreads, agent.waiting.state) { _, _, _ -> }.conflate()

    override val stopped: Boolean get() = ExitMarker.exited
    override fun project(id: String): Project? = threads.project(id)
    override fun thread(id: String): ChatThread? = threads.thread(id)
    override fun running(thread: String) = thread in agent.runningThreads.value

    override fun occupant(project: String, except: String?): String? =
        agent.runningThreads.value.filter { it != except }.mapNotNull(threads::thread).firstOrNull { it.projectId == project }?.title

    override fun delivery(thread: String, id: String): Delivery? =
        deliveryOf(threads.thread(thread), agent.waiting.items(thread), id)

    override fun unavailable(project: String, thread: String?, backend: AgentBackend): String? {
        val target = threads.project(project) ?: return "项目已不存在"
        val bound = thread?.let { threads.thread(it) ?: return "绑定的会话已不存在" }
        return when {
            bound != null && (bound.archived || bound.backend != backend || bound.projectId != project) -> "绑定的会话已归档或已更换，请重新选择"
            active() != backend -> "当前使用 ${active().label}，此任务绑定 ${backend.label}。请手动切换后继续"
            agent.snapshot.value.backends.any { it.id == backend.wire && it.authMissing } -> "${backend.label} 尚未登录，登录后可继续"
            target.browserOnly -> "此项目不能运行任务"
            else -> null
        }
    }

    override suspend fun ready() {
        check(!stopped) { "Mio 已退出" }
        if (!MainActivity.inForeground && !AgentHostService.begin(context)) error(BACKGROUND_BLOCKED)
        wake()
        if (!engine.status.value.ready) engine.start()
        val state = withTimeoutOrNull(120_000) {
            agent.hostState.first { it.phase == AgentChatController.HostPhase.CONNECTED || it.phase == AgentChatController.HostPhase.FAILED }
        }
        check(state?.phase == AgentChatController.HostPhase.CONNECTED) { state?.error ?: "Agent 主机没有就绪" }
        withTimeoutOrNull(20_000) { agent.snapshotReady.first { it } }
    }

    override suspend fun createThread(run: TaskRun, plan: TaskPlan?): String =
        threads.createTask(run.project, run.backend, plan?.source, run.title).id

    override suspend fun submit(thread: String, text: String, model: String?): String {
        if (model != null) agent.useModel(thread, model)
        agent.clearNotice()
        return agent.submit(thread, text, emptyList())
            ?: error(agent.notice.value ?: "会话暂时不能接收消息，请打开会话查看")
    }

    override fun stop(thread: String) = agent.stop(thread)
    override fun notify(run: TaskRun) {
        if (!MainActivity.inForeground) TaskNotifications.post(context, run)
        else TaskNotifications.copy(run)?.let { toast(it.title + "：" + run.title) }
    }
    override suspend fun exec(project: Project, command: String, directory: String, timeoutMs: Long) =
        guest.run(project, command, directory, timeoutMs)
    override suspend fun files(project: Project, pattern: String) = guest.files(project, pattern)
}
