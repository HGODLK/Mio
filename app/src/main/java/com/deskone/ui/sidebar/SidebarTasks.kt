package com.deskone.ui.sidebar

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.motion.deskTween
import com.deskone.core.model.AgentTask
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.core.model.TaskPhase
import com.deskone.core.model.ToolCallStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.PhaseLabel
import com.deskone.ui.components.SpringReveal

internal data class SidebarTask(
    val thread: ChatThread,
    val task: AgentTask,
)

internal data class SidebarTaskGroup(
    val projectId: String,
    val title: String,
    val tasks: List<SidebarTask>,
)

/** 待授权/待回答排最前，其后运行中、待核对、异常、完成、空闲。 */
internal fun sidebarTaskPriority(phase: TaskPhase): Int = when (phase) {
    TaskPhase.APPROVAL -> 0
    TaskPhase.QUESTION -> 1
    TaskPhase.RUNNING -> 2
    TaskPhase.UNKNOWN -> 3
    TaskPhase.FAILED -> 4
    TaskPhase.DONE -> 5
    TaskPhase.IDLE -> 6
}

internal fun sidebarTaskGroupPriority(group: SidebarTaskGroup): Int =
    group.tasks.minOfOrNull { sidebarTaskPriority(it.task.phase) } ?: Int.MAX_VALUE

/** 会话进度说明：优先显示当前运行中的工具名，便于在侧栏判断任务推进。 */
internal fun sidebarTaskProgressText(task: SidebarTask): String = when (task.task.phase) {
    TaskPhase.APPROVAL -> "等待授权"
    TaskPhase.QUESTION -> "等待回答"
    TaskPhase.RUNNING -> {
        val tool = task.thread.messages.lastOrNull()
            ?.toolCalls
            ?.lastOrNull { it.status == ToolCallStatus.RUNNING }
            ?.name
            ?.takeIf { it.isNotBlank() }
        if (tool != null) "运行中 · $tool" else "运行中"
    }
    TaskPhase.UNKNOWN -> "待核对"
    TaskPhase.FAILED -> "异常"
    TaskPhase.DONE -> "已完成"
    TaskPhase.IDLE -> "空闲"
}

/**
 * 按工作区 + 会话分组任务：待授权优先，其次最近更新；工作区组之间同样按最高优先级排序，
 * 优先级相同的保持工作区原顺序。只包含运行中任务时仍按工作区分组。
 */
internal fun groupSidebarTasks(
    threads: List<ChatThread>,
    projects: List<Project>,
    running: Set<String>,
    includeOnlyRunning: Boolean = false,
): List<SidebarTaskGroup> {
    val projectOrder = projects.withIndex().associate { it.value.id to it.index }
    val records = threads.asSequence()
        .filter { it.id in running || (!includeOnlyRunning && !it.archived && it.messages.isNotEmpty()) }
        .map { SidebarTask(it, AgentTask.of(it, it.id in running)) }
        .toList()
    if (records.isEmpty()) return emptyList()
    return records.groupBy { it.thread.projectId }.map { (projectId, items) ->
        SidebarTaskGroup(
            projectId = projectId,
            title = projects.firstOrNull { it.id == projectId }?.name ?: "工作区不可用",
            tasks = items.sortedWith(
                compareBy<SidebarTask> { sidebarTaskPriority(it.task.phase) }
                    .thenByDescending { it.thread.updatedAt },
            ),
        )
    }.sortedWith(
        compareBy<SidebarTaskGroup> { sidebarTaskGroupPriority(it) }
            .thenBy { projectOrder[it.projectId] ?: Int.MAX_VALUE },
    )
}

/** 运行中任务入口：只在有运行中任务时动画展开，全部结束后自动收起。 */
@Composable
internal fun SidebarRunningTasksEntry(
    graph: AppGraph,
    onOpenTasks: () -> Unit,
    onOpenThread: (ChatThread) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val running = activeTaskThreads(graph)
    val groups = remember(threads, projects, running) {
        groupSidebarTasks(threads, projects, running, includeOnlyRunning = true)
    }
    // 收起动画期间保留最后一次任务内容，避免任务结束时高度瞬间塌成 0。
    var shown by remember { mutableStateOf(groups) }
    LaunchedEffect(groups) {
        if (groups.isNotEmpty()) shown = groups
    }
    val expanded = groups.isNotEmpty()
    SpringReveal(
        visible = expanded,
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        if (shown.isNotEmpty()) {
            val taskCount = shown.sumOf { it.tasks.size }
            // 任务增减时入口与下方侧栏项一起平滑让位，头部卡片保持轻量无重动画。
            Column(
                modifier = Modifier.animateContentSize(deskTween(240)),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.accentSoft)
                        .clickable(onClick = onOpenTasks)
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.Dashboard, null, tint = palette.accent, modifier = Modifier.size(15.dp))
                    Text(
                        "Agent 任务 · 运行中 $taskCount",
                        color = palette.textPrimary,
                        fontSize = DeskType.detail,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text("查看全部", color = palette.accent, fontSize = DeskType.caption, maxLines = 1)
                }
                shown.forEach { group ->
                    key(group.projectId) {
                        Text(
                            group.title,
                            color = palette.textMuted,
                            fontSize = DeskType.micro,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 6.dp, top = 2.dp),
                        )
                        group.tasks.forEach { task ->
                            key(task.thread.id) {
                                Box(Modifier.fillMaxWidth().sidebarEnterOnce(task.thread.id)) {
                                    SidebarTaskRow(graph = graph, task = task, onJump = { onOpenThread(task.thread) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 内部任务页：按工作区与会话分组展示全部/运行中任务，待授权优先，支持停止、追加与跳转。 */
@Composable
internal fun SidebarTasksPage(
    graph: AppGraph,
    uiState: SidebarUiState,
    onCollapse: (() -> Unit)?,
    onJump: (ChatThread) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val running = activeTaskThreads(graph)
    val shell by graph.shell.state.collectAsState()
    val notice by graph.agent.notice.collectAsState()
    val groups = remember(threads, projects, running, uiState.tasksOnlyRunning) {
        groupSidebarTasks(threads, projects, running, includeOnlyRunning = uiState.tasksOnlyRunning)
    }
    val pending = groups.sumOf { group -> group.tasks.count { it.task.gate != null || it.task.question != null } }
    Column(modifier.fillMaxSize()) {
        SidebarPageHeader("Agent 任务", onBack = { uiState.back() }, onCollapse = onCollapse)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${running.size} 个活动会话 · $pending 项待处理",
                color = palette.textSecondary,
                fontSize = DeskType.caption,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (uiState.tasksOnlyRunning) "显示全部" else "只看运行中",
                color = palette.accent,
                fontSize = DeskType.caption,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { uiState.tasksOnlyRunning = !uiState.tasksOnlyRunning }
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            )
        }
        shell.toast?.let {
            Text(it.text, color = palette.approval, fontSize = DeskType.caption, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        }
        notice?.let {
            Text(
                it,
                color = palette.approval,
                fontSize = DeskType.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .clickable { graph.agent.clearNotice() },
            )
        }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(uiState.scrollMemory.stateFor(uiState.page))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (groups.isEmpty()) {
                SidebarSectionHint(if (uiState.tasksOnlyRunning) "暂无运行中的任务" else "暂无任务")
            }
            groups.forEach { group ->
                key(group.projectId) {
                    SidebarSectionHeading(group.title)
                    group.tasks.forEach { task ->
                        key(task.thread.id) {
                            SidebarTaskRow(graph = graph, task = task, onJump = {
                                graph.agent.selectSubagent(task.thread.id, null)
                                onJump(task.thread)
                            })
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun SidebarTaskRow(
    graph: AppGraph,
    task: SidebarTask,
    onJump: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val thread = task.thread
    var appendOpen by remember(thread.id) { mutableStateOf(false) }
    var appending by remember(thread.id) { mutableStateOf(false) }
    var appendText by remember(thread.id) { mutableStateOf("") }
    var appendError by remember(thread.id) { mutableStateOf<String?>(null) }
    val runningThreads by graph.agent.runningThreads.collectAsState()
    val running = thread.id in runningThreads
    val gate = task.task.gate
    val question = task.task.question
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.low)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f).clickable(onClick = onJump)) {
                Text(
                    thread.title,
                    color = palette.textPrimary,
                    fontSize = DeskType.detail,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    sidebarTaskProgressText(task),
                    color = when (task.task.phase) {
                        TaskPhase.APPROVAL, TaskPhase.QUESTION -> palette.approval
                        TaskPhase.FAILED -> palette.danger
                        TaskPhase.RUNNING -> palette.accent
                        else -> palette.textMuted
                    },
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PhaseLabel(task.task.phase)
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (gate != null) {
                SidebarTextAction("允许一次", color = palette.accent) {
                    graph.agent.approveGate(thread.id, gate.id)
                }
                SidebarTextAction("拒绝", color = palette.danger) {
                    graph.agent.denyGate(thread.id, gate.id)
                }
            }
            if (question != null) {
                SidebarTextAction("去回答", color = palette.approval, onClick = onJump)
            }
            Spacer(Modifier.weight(1f))
            if (running) {
                SidebarTextAction("停止", color = palette.danger) { graph.agent.stop(thread.id) }
                SidebarTextAction("追加", color = palette.accent) {
                    appendOpen = !appendOpen
                    appendError = null
                }
            }
            SidebarTextAction("跳转", color = palette.textSecondary, onClick = onJump)
        }
        if (appendOpen && running) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(palette.container)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    if (appendText.isEmpty()) Text("追加一条指令…", color = palette.textMuted, fontSize = DeskType.caption)
                    BasicTextField(
                        value = appendText,
                        onValueChange = { appendText = it; appendError = null },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.caption),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SidebarTextAction(
                    if (appending) "发送中" else "发送",
                    color = palette.accent,
                    enabled = !appending && appendText.isNotBlank(),
                ) {
                    val text = appendText.trim()
                    if (text.isNotEmpty()) {
                        appending = true
                        graph.agent.appendInstruction(thread.id, text) { error ->
                            appending = false
                            appendError = error
                            if (error == null) {
                                if (appendText.trim() == text) {
                                    appendText = ""
                                    appendOpen = false
                                }
                                graph.shell.showToast("已提交追加指令")
                            }
                        }
                    }
                }
            }
        }
        appendError?.let {
            Text(it, color = palette.danger, fontSize = DeskType.caption, lineHeight = 16.sp)
        }
    }
}