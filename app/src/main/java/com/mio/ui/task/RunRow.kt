package com.mio.ui.task

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.ChatThread
import com.mio.task.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.openWorkspaceFile
import com.mio.ui.settings.SettingsReveal
import java.time.ZoneId
import kotlinx.coroutines.delay

/** 一次运行：收起时看状态与进度，展开后看条件、日志、时间线、产物和处理动作。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RunRow(graph: AppGraph, item: TaskItem, run: TaskRun, project: String, open: Boolean, onToggle: () -> Unit, thread: ChatThread?, onOpenThread: (ChatThread) -> Unit) {
    val palette = LocalDeskPalette.current
    var editing by remember(run.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low)) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.title, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.urgent) Text(item.stateLabel, color = palette.approval, fontSize = DeskType.caption) else RunBadge(run.state)
            }
            Text(listOfNotNull(project, run.backend.label, if (run.plan != null) "计划" else null).joinToString(" · "),
                color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            RunProgress(run)
            if (run.reason.isNotBlank()) Text(run.reason, color = palette.textSecondary, fontSize = DeskType.caption, maxLines = if (open) 8 else 2, overflow = TextOverflow.Ellipsis)
        }
        SettingsReveal(open) { RunDetails(graph, run) }
        FlowRow(Modifier.padding(horizontal = 4.dp)) {
            val gate = item.task?.gate
            if (thread != null && gate != null) {
                TaskAction("允许一次") { graph.agent.approveGate(thread.id, gate.id) }
                TaskAction("拒绝", palette.danger) { graph.agent.denyGate(thread.id, gate.id) }
            }
            if (run.state == RunState.CONFIRM) run.goal?.checks?.filter { check -> run.results.any { it.check == check.id && it.status == CheckStatus.WAITING } }?.forEach { check ->
                TaskAction("通过：" + check.summary.take(12)) { graph.tasks.confirm(run.id, check.id, true) }
                TaskAction("未通过", palette.danger) { graph.tasks.confirm(run.id, check.id, false) }
            }
            val idle = !run.state.active
            if (idle && run.delivery == null && run.state != RunState.SKIPPED && run.state != RunState.STOPPED) TaskAction("继续") { graph.tasks.resume(run.id) }
            if (idle && run.delivery != null && run.goal != null) {
                TaskAction("重新检查") { graph.tasks.recheck(run.id) }
                if (run.state != RunState.PASSED && run.results.any { it.status == CheckStatus.FAILED }) TaskAction("继续修复") { graph.tasks.repair(run.id) }
            }
            if (open && idle) TaskAction("完成条件", palette.textSecondary) { editing = true }
            if (run.plan != null && run.state.ended) TaskAction(if (run.state == RunState.SKIPPED) "补跑" else "再次运行") { graph.tasks.again(run.id) }
            if (thread != null) TaskAction(if (item.task?.question != null) "去回答" else "打开会话", palette.textSecondary) { onOpenThread(thread) }
            if (run.state.active) TaskAction(if (run.state == RunState.QUEUED) "取消" else "停止", palette.danger) { graph.tasks.stop(run.id) }
            else if (run.state.attention) TaskAction("不再处理", palette.textSecondary) { graph.tasks.stop(run.id) }
            else if (open) TaskAction("删除记录", palette.danger) { graph.tasks.remove(run.id) }
        }
    }
    // 换了条件后旧结果不再有效，需要重新检查。
    if (editing) GoalEditor(graph, run.project, run.goal, { editing = false }) { goal ->
        graph.tasks.store.update(run.id) { it.copy(goal = goal, results = emptyList()) }
    }
}

/** 用时每秒刷新，只影响这一行文字。 */
@Composable
private fun RunProgress(run: TaskRun) {
    val now by produceState(System.currentTimeMillis(), run.id, run.state) {
        while (run.state.active) { value = System.currentTimeMillis(); delay(1000) }
    }
    val start = run.startedAt ?: return
    val text = buildList {
        add("用时 " + elapsedLabel((run.endedAt ?: now) - start) + run.goal?.let { " / ${it.minutes} 分" }.orEmpty())
        run.goal?.let { add("条件 ${run.passed}/${it.checks.size}") }
        if (run.goal?.autoFix == true) add("修复 ${run.fixes}/${run.goal.maxFixes}")
    }.joinToString(" · ")
    Text(text, color = LocalDeskPalette.current.textSecondary, fontSize = DeskType.caption)
}

@Composable
private fun RunDetails(graph: AppGraph, run: TaskRun) {
    val palette = LocalDeskPalette.current
    val zone = remember { ZoneId.systemDefault().id }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (run.prompt.isNotBlank()) Text(run.prompt, color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 6, overflow = TextOverflow.Ellipsis)
        run.goal?.checks?.forEach { check ->
            val result = run.results.find { it.check == check.id }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(check.summary, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.caption)
                    Text(when (result?.status) {
                        CheckStatus.PASSED -> "通过"; CheckStatus.FAILED -> "未通过"; CheckStatus.WAITING -> "待确认"; CheckStatus.SKIPPED -> "未执行"; null -> "未检查"
                    }, color = when (result?.status) { CheckStatus.PASSED -> palette.cdp; CheckStatus.FAILED -> palette.danger; CheckStatus.WAITING -> palette.approval; else -> palette.textMuted }, fontSize = DeskType.caption)
                }
                if (result != null) Text(result.detail + if (result.millis > 0) " · 用时 ${elapsedLabel(result.millis)}" else "", color = palette.textMuted, fontSize = DeskType.caption)
                if (!result?.log.isNullOrBlank()) SelectionContainer {
                    Text(result!!.log, Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(8.dp)).background(palette.container)
                        .verticalScroll(rememberScrollState()).padding(8.dp), color = palette.textSecondary, fontSize = DeskType.micro, fontFamily = FontFamily.Monospace)
                }
                result?.files?.forEach { path ->
                    Text(path, Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        if (graph.threads.selectedProjectId.value != run.project) graph.threads.selectProject(run.project)
                        openWorkspaceFile(graph, path)
                    }.padding(vertical = 5.dp), color = palette.accent, fontSize = DeskType.caption)
                }
            }
        }
        run.events.takeLast(20).forEach { event ->
            Text(planTime(event.at, zone) + "  " + event.text, color = palette.textMuted, fontSize = DeskType.micro)
        }
    }
}
