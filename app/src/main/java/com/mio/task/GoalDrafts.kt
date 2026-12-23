package com.mio.task

import com.mio.AppGraph
import com.mio.dsh.AgentInputImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 各会话输入框里待发送的完成条件；发送受理后清空。 */
internal object GoalDrafts {
    private val _state = MutableStateFlow<Map<String, TaskGoal>>(emptyMap())
    val state: StateFlow<Map<String, TaskGoal>> = _state.asStateFlow()

    fun put(thread: String, goal: TaskGoal?) = _state.update { if (goal == null) it - thread else it + (thread to goal) }
}

/** 发送输入；带有完成条件时同时登记一次任务。 */
internal fun AppGraph.sendInput(thread: String, text: String, images: List<AgentInputImage>): Boolean {
    val goal = GoalDrafts.state.value[thread] ?: return agent.enqueueOrSend(thread, text, images)
    val target = threads.thread(thread) ?: return false
    val id = agent.submit(thread, text, images) ?: return false
    val title = threads.thread(thread)?.title ?: target.title
    tasks.track(TaskRun(target.projectId, thread, target.backend, title, text, goal), id)
    GoalDrafts.put(thread, null)
    return true
}
