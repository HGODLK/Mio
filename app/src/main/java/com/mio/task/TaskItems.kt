package com.mio.task

import com.mio.core.model.AgentBackend
import com.mio.core.model.AgentTask
import com.mio.core.model.ChatThread
import com.mio.core.model.TaskPhase

internal enum class TaskSection(val label: String) { ATTENTION("需处理"), ACTIVE("进行中"), PLANS("计划"), HISTORY("历史") }

/** 任务中心的一行：有记录的运行，或没有完成条件的普通对话。 */
internal data class TaskItem(
    val key: String,
    val section: TaskSection,
    val project: String,
    val backend: AgentBackend,
    val title: String,
    val at: Long,
    val run: TaskRun? = null,
    val task: AgentTask? = null,
    /** 等待审批或回答，始终置顶。 */
    val urgent: Boolean = false,
)

internal data class TaskFilter(val project: String? = null, val backend: AgentBackend? = null, val state: String? = null)

internal val TaskItem.stateLabel: String get() = when {
    urgent -> task?.phase?.label.orEmpty()
    run != null -> run.state.label
    else -> task?.phase?.label.orEmpty()
}

/** 正在被某次运行跟踪的会话只显示一行，不重复列出。 */
internal fun taskItems(runs: List<TaskRun>, threads: List<ChatThread>, running: Set<String>): List<TaskItem> {
    val byThread = threads.associateBy { it.id }
    val tracked = runs.filter { !it.state.ended }.mapNotNull { it.thread }.toSet()
    val rows = runs.map { run ->
        val thread = run.thread?.let(byThread::get)
        val task = thread?.let { AgentTask.of(it, it.id in running) }?.takeIf { !run.state.ended }
        val urgent = task?.gate != null || task?.question != null
        TaskItem("run-" + run.id, when {
            urgent || run.state.attention -> TaskSection.ATTENTION
            run.state.active -> TaskSection.ACTIVE
            else -> TaskSection.HISTORY
        }, run.project, run.backend, run.title.ifBlank { thread?.title ?: "任务" }, run.endedAt ?: run.startedAt ?: run.createdAt, run, task, urgent)
    }
    val chats = threads.filter { it.id !in tracked && !it.archived && it.messages.isNotEmpty() || it.id in running && it.id !in tracked }.mapNotNull { thread ->
        val task = AgentTask.of(thread, thread.id in running)
        val urgent = task.gate != null || task.question != null
        val section = when {
            urgent || task.phase == TaskPhase.FAILED || task.phase == TaskPhase.UNKNOWN -> TaskSection.ATTENTION
            task.phase == TaskPhase.RUNNING -> TaskSection.ACTIVE
            task.phase == TaskPhase.DONE -> TaskSection.HISTORY
            else -> return@mapNotNull null
        }
        TaskItem("chat-" + thread.id, section, thread.projectId, thread.backend, thread.title, thread.updatedAt, task = task, urgent = urgent)
    }
    return (rows + chats).sortedWith(compareByDescending<TaskItem> { it.urgent }.thenByDescending { it.at })
}

internal fun List<TaskItem>.filtered(filter: TaskFilter) = filter {
    (filter.project == null || it.project == filter.project) && (filter.backend == null || it.backend == filter.backend) &&
        (filter.state == null || it.stateLabel == filter.state)
}

internal fun elapsedLabel(millis: Long): String {
    val seconds = (millis / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "$seconds 秒"
        seconds < 3600 -> "${seconds / 60} 分 ${seconds % 60} 秒"
        else -> "${seconds / 3600} 小时 ${seconds % 3600 / 60} 分"
    }
}
