package com.deskone.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.AgentTask
import com.deskone.core.model.TaskPhase
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.QuestionGateCard
import com.deskone.ui.chat.SafetyGateCard
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.DeskModalDialog

@Composable
internal fun AgentTaskBoard(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val running by graph.agent.runningThreads.collectAsState()
    val tasks = remember(threads, running) {
        threads.filter { it.id in running || (!it.archived && it.messages.isNotEmpty()) }
            .map { AgentTask.of(it, it.id in running) }
            .sortedWith(compareBy<AgentTask> { if (it.thread.id in running) it.phase.ordinal else 3 }
                .thenByDescending { it.thread.updatedAt })
    }
    var onlyActive by remember { mutableStateOf(false) }
    val pending = tasks.count { it.gate != null || it.question != null }
    val visible = if (onlyActive) tasks.filter { it.thread.id in running } else tasks
    DeskModalDialog({ graph.shell.setTasks(false) }, Modifier.widthIn(max = 720.dp).fillMaxWidth(0.96f).fillMaxHeight(0.84f)) { close ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Agent 任务", Modifier.weight(1f), fontSize = DeskType.title, color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
            DeskIconButton(Icons.Rounded.Close, "关闭", close)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${running.size} 项活动 · $pending 项待处理", Modifier.weight(1f), color = palette.textSecondary, fontSize = DeskType.detail)
            Text(if (onlyActive) "显示全部" else "只看活动", Modifier.clip(RoundedCornerShape(8.dp))
                .clickable { onlyActive = !onlyActive }.padding(7.dp), color = palette.accent, fontSize = DeskType.detail)
        }
        val shell by graph.shell.state.collectAsState()
        shell.toast?.let { Text(it.text, color = palette.approval, fontSize = DeskType.caption) }
        val notice by graph.agent.notice.collectAsState()
        notice?.let { Text(it, Modifier.clickable { graph.agent.clearNotice() }, color = palette.approval, fontSize = DeskType.caption, maxLines = 2) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (visible.isEmpty()) item { Text("暂无任务", color = palette.textMuted) }
            items(visible, key = { it.thread.id }) { task ->
                val thread = task.thread
                val project = projects.find { it.id == thread.projectId }?.name ?: "工作区不可用"
                Column(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.low).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f).clickable {
                            graph.threads.selectThread(thread.id)
                            graph.shell.revealChat()
                            close()
                        }) {
                            Text(thread.title, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = DeskType.body)
                            Text("$project · ${thread.backend.label}", color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = DeskType.caption)
                        }
                        PhaseLabel(task.phase)
                        if (thread.id in running) Text("停止", Modifier.clickable { graph.agent.stop(thread.id) }.padding(6.dp),
                            color = palette.danger, fontSize = DeskType.detail)
                    }
                    task.gate?.let { gate ->
                        key(gate.id) {
                            Text(gate.toolName, color = palette.textSecondary, fontSize = DeskType.detail)
                            SafetyGateCard(gate, { graph.agent.approveGate(thread.id, gate.id) }, { graph.agent.denyGate(thread.id, gate.id) })
                        }
                    }
                    task.question?.let { question ->
                        key(question.eventId) {
                            QuestionGateCard(question,
                                { choices, text -> graph.agent.answerQuestion(thread.id, question.eventId, choices, text) },
                                { graph.agent.rejectQuestion(thread.id, question.eventId) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhaseLabel(phase: TaskPhase) {
    val palette = LocalDeskPalette.current
    val tint by animateColorAsState(when (phase) {
        TaskPhase.APPROVAL, TaskPhase.QUESTION, TaskPhase.UNKNOWN -> palette.approval
        TaskPhase.RUNNING -> palette.dshAccent
        TaskPhase.FAILED -> palette.danger
        TaskPhase.DONE -> palette.cdp
        TaskPhase.IDLE -> palette.textMuted
    }, deskTween(160), label = "任务状态")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (phase == TaskPhase.RUNNING) CircularProgressIndicator(Modifier.size(12.dp), color = tint, strokeWidth = 1.5.dp)
        Text(phase.label, color = tint, fontSize = DeskType.caption)
    }
}
