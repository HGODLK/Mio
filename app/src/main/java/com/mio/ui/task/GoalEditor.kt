package com.mio.ui.task

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.task.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.DeskModalDialog
import com.mio.ui.settings.*

private val EmptyGoal = TaskGoal(emptyList())

/** 编辑完成条件。命令按填写内容在工作区执行，因此始终展示实际目录和命令。 */
@Composable
internal fun GoalEditor(graph: AppGraph, project: String, initial: TaskGoal?, onDismiss: () -> Unit, onSave: (TaskGoal?) -> Unit) {
    DeskModalDialog(onDismiss, Modifier.widthIn(max = 560.dp).fillMaxWidth(.94f)) { close ->
        var goal by remember { mutableStateOf(initial ?: EmptyGoal) }
        Text("完成条件", color = LocalDeskPalette.current.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GoalFields(graph, project, goal) { goal = it }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (initial != null) TextButton({ onSave(null); close() }) { Text("移除", color = LocalDeskPalette.current.danger) }
            Spacer(Modifier.weight(1f))
            TextButton(close) { Text("取消") }
            TextButton({ onSave(goal); close() }, enabled = goal.valid) { Text("使用") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalFields(graph: AppGraph, project: String, goal: TaskGoal, change: (TaskGoal) -> Unit) {
    val palette = LocalDeskPalette.current
    val book by graph.tasks.store.state.collectAsState()
    val root = graph.threads.project(project)?.guestPath.orEmpty()
    val templates = book.templates[project].orEmpty()
    if (templates.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        templates.forEach { item -> SettingsChoice(item.name, false, { change(item.goal) }) }
    }
    goal.checks.forEach { check ->
        key(check.id) {
            fun update(next: TaskCheck) = change(goal.copy(checks = goal.checks.map { if (it.id == next.id) next else it }))
            SettingsCard {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(check.kind.label, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.detail)
                    DeskIconButton(Icons.Rounded.Close, "删除此条件", { change(goal.copy(checks = goal.checks - check)) })
                }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        check.kind.runsCommand -> {
                            SettingsField("命令", check.command, { update(check.copy(command = it)) }, Modifier.fillMaxWidth(),
                                placeholder = if (check.kind == CheckKind.TEST) "./gradlew test --rerun" else "./gradlew assembleDebug", mono = true, singleLine = false)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsField("目录", check.directory, { update(check.copy(directory = it.trim())) }, Modifier.weight(1f), placeholder = "工作区根目录", mono = true)
                                if (check.kind == CheckKind.COMMAND) SettingsField("退出码", check.exitCode.toString(),
                                    { text -> update(check.copy(exitCode = text.filter(Char::isDigit).take(3).toIntOrNull() ?: 0)) },
                                    Modifier.width(92.dp), keyboardType = KeyboardType.Number)
                            }
                            SettingsCaption("在 " + root + (if (check.directory.isBlank()) "" else "/" + check.directory) + " 执行")
                        }
                        check.kind == CheckKind.FILE -> {
                            SettingsField("路径", check.path, { update(check.copy(path = it.trim())) }, Modifier.fillMaxWidth(), placeholder = "app/build/**/*.apk", mono = true)
                            SettingsCaption("只认本轮新生成或更新的文件，支持 * 和 **")
                        }
                        else -> SettingsField("确认内容", check.note, { update(check.copy(note = it)) }, Modifier.fillMaxWidth(), placeholder = "例如：界面显示正常")
                    }
                    if (!check.valid && (check.path.isNotBlank() || check.directory.isNotBlank())) SettingsCaption("路径需在工作区内，不能使用绝对路径或 ..")
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CheckKind.entries.forEach { kind -> SettingsChoice("＋ " + kind.label, false, { change(goal.copy(checks = goal.checks + TaskCheck(kind))) }) }
    }
    SettingsReveal(goal.checks.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsCard {
                if (goal.checks.size > 1) SettingsRow("满足方式", if (goal.all) "全部满足才算达标" else "任一满足即达标") {
                    TaskPick("", listOf(true to "全部满足", false to "任一满足"), goal.all) { change(goal.copy(all = it)) }
                }
                SettingsRow("未通过时自动修复", "把失败摘要送回同一会话，由同一 Agent 继续", { change(goal.copy(autoFix = !goal.autoFix)) }) {
                    Switch(goal.autoFix, { change(goal.copy(autoFix = it)) })
                }
                SettingsReveal(goal.autoFix) {
                    SettingsRow("最多修复", "达到次数后转为需处理") {
                        TaskPick("", listOf(1, 2, 3, 5, 10).map { it to "$it 次" }, goal.maxFixes) { change(goal.copy(maxFixes = it)) }
                    }
                }
                SettingsRow("总时限", "到时停止检查和续跑") {
                    TaskPick("", listOf(15 to "15 分钟", 30 to "30 分钟", 60 to "1 小时", 120 to "2 小时", 360 to "6 小时"), goal.minutes) { change(goal.copy(minutes = it)) }
                }
            }
            TemplateSave(graph, project, goal)
        }
    }
}

@Composable
private fun TemplateSave(graph: AppGraph, project: String, goal: TaskGoal) {
    var name by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsField("存为项目模板", name, { name = it.take(24) }, Modifier.weight(1f), placeholder = "例如：单测和 APK")
        SettingsChoice("保存", false, {
            graph.tasks.store.edit { book ->
                val rows = book.templates[project].orEmpty().filterNot { it.name == name.trim() } + TaskTemplate(name.trim(), goal)
                book.copy(templates = book.templates + (project to rows))
            }
            name = ""
            graph.shell.showToast("已保存模板")
        }, enabled = goal.valid && name.isNotBlank())
    }
}
