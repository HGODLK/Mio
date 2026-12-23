package com.mio.ui.task

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.task.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskModalDialog
import com.mio.ui.settings.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val stamp = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm")

internal fun planTime(at: Long, zone: String): String =
    runCatching { Instant.ofEpochMilli(at).atZone(ZoneId.of(zone)).format(stamp) }.getOrDefault("时区无效")

internal fun planRule(plan: TaskPlan): String {
    val time = "%02d:%02d".format(plan.hour, plan.minute)
    return when (plan.repeat) {
        Repeat.ONCE -> "${plan.date} $time"
        Repeat.DAILY -> "每天 $time"
        Repeat.WEEKLY -> "每周" + plan.days.sorted().joinToString("、") { "一二三四五六日"[it - 1].toString() } + " $time"
        Repeat.INTERVAL -> "每 ${plan.intervalMinutes} 分钟"
    }
}

internal fun newPlan(graph: AppGraph): TaskPlan {
    val thread = graph.threads.thread(graph.threads.selectedThreadId.value)
    val backend = graph.settings.agentBackend.value
    return TaskPlan("", graph.threads.selectedProjectId.value, backend, "", zone = ZoneId.systemDefault().id,
        source = thread?.takeIf { it.backend == backend }?.let(ModelSourceRef::fromThread), date = LocalDate.now().plusDays(1).toString())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanEditor(graph: AppGraph, initial: TaskPlan, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val projects by graph.threads.projects.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val snapshot by graph.agent.snapshot.collectAsState()
    val sourceModels by graph.agent.sourceModels.collectAsState()
    DeskModalDialog(onDismiss, Modifier.widthIn(max = 600.dp).fillMaxWidth(.94f)) { close ->
        var plan by remember { mutableStateOf(initial) }
        var custom by remember { mutableStateOf(initial.goal != null) }
        val upcoming = remember(plan) { plan.times(System.currentTimeMillis(), 3) }
        val backends = AgentBackend.entries.filter { item -> snapshot.backends.any { it.id == item.wire && it.installed } || item == plan.backend }.filter { it != AgentBackend.NONE }
        val sources = remember(plan.backend) { planSources(graph, plan.backend) }
        // 官方登录的模型列表按需读取一次，不提交模型请求。
        LaunchedEffect(plan.backend, plan.source) { plan.source?.let { graph.agent.probeSourceModels(plan.backend, it) } }
        val models = remember(plan.backend, plan.source, sourceModels) { planModels(graph, plan) }
        Text(if (graph.tasks.store.plan(initial.id) == null) "新建计划" else "编辑计划", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsField("名称", plan.title, { plan = plan.copy(title = it.take(60)) }, Modifier.fillMaxWidth(), placeholder = "例如：每晚跑测试")
            SettingsField("任务内容", plan.prompt, { plan = plan.copy(prompt = it) }, Modifier.fillMaxWidth(), placeholder = "发给 Agent 的内容，请勿填写密钥", singleLine = false)
            SettingsCard {
                SettingsRow("项目") { TaskPick("", projects.filterNot { it.browserOnly }.map { it.id to it.name }, plan.project) { plan = plan.copy(project = it, thread = null, goal = plan.goal) } }
                SettingsRow("Agent", "到时使用的不是它时会暂停提示，不会自动更换") {
                    TaskPick("", backends.map { it to it.label }, plan.backend) { plan = plan.copy(backend = it, thread = null, source = null, model = null) }
                }
                SettingsReveal(plan.thread == null && sources.isNotEmpty()) {
                    SettingsRow("模型服务") { TaskPick("", sources, plan.source) { plan = plan.copy(source = it, model = null) } }
                }
                SettingsReveal(plan.thread == null && models.isNotEmpty()) {
                    SettingsRow("模型") { TaskPick("", listOf<Pair<String?, String>>(null to "默认") + models, plan.model) { plan = plan.copy(model = it) } }
                }
                SettingsRow("会话", if (plan.thread == null) "每次新建独立会话" else "在已有会话中继续") {
                    TaskPick("", listOf<Pair<String?, String>>(null to "每次新建") + threads.filter {
                        it.projectId == plan.project && it.backend == plan.backend && !it.archived && !it.isDraft }.take(30).map { it.id to it.title.take(24) }, plan.thread) { plan = plan.copy(thread = it) }
                }
            }
            SettingsCard {
                SettingsRow("重复") { TaskPick("", Repeat.entries.map { it to it.label }, plan.repeat) { plan = plan.copy(repeat = it, anchor = System.currentTimeMillis()) } }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsReveal(plan.repeat == Repeat.ONCE) {
                        SettingsField("日期", plan.date, { plan = plan.copy(date = it.trim()) }, Modifier.fillMaxWidth(), placeholder = "2026-01-31")
                    }
                    SettingsReveal(plan.repeat == Repeat.WEEKLY) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            (1..7).forEach { day -> SettingsChoice("一二三四五六日"[day - 1].toString(), day in plan.days, {
                                plan = plan.copy(days = if (day in plan.days) plan.days - day else plan.days + day) }) }
                        }
                    }
                    SettingsReveal(plan.repeat == Repeat.INTERVAL) {
                        SettingsField("间隔（分钟，最少 $MIN_INTERVAL_MINUTES）", plan.intervalMinutes.toString(),
                            { text -> plan = plan.copy(intervalMinutes = text.filter(Char::isDigit).take(5).toIntOrNull() ?: 0) }, Modifier.fillMaxWidth(), keyboardType = KeyboardType.Number)
                    }
                    SettingsReveal(plan.repeat != Repeat.INTERVAL) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TaskPick("时", (0..23).map { it to "%02d".format(it) }, plan.hour) { plan = plan.copy(hour = it) }
                            TaskPick("分", (0..55 step 5).toMutableList().apply { if (plan.minute !in this) add(plan.minute) }.map { it to "%02d".format(it) }, plan.minute) { plan = plan.copy(minute = it) }
                        }
                    }
                    SettingsField("时区", plan.zone, { plan = plan.copy(zone = it.trim()) }, Modifier.fillMaxWidth(), mono = true)
                }
            }
            SettingsCard {
                PlanSwitch("需要联网", null, plan.network) { plan = plan.copy(network = it) }
                PlanSwitch("需要充电", null, plan.charging) { plan = plan.copy(charging = it) }
                PlanSwitch("只读任务", "确认不会改动文件时开启，可与同一工作区的其他任务并行", plan.readOnly) { plan = plan.copy(readOnly = it) }
                PlanSwitch("设置完成条件", null, custom) { custom = it; if (!it) plan = plan.copy(goal = null) }
            }
            SettingsReveal(custom) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GoalFields(graph, plan.project, plan.goal ?: TaskGoal(emptyList())) { plan = plan.copy(goal = it) }
                }
            }
            SettingsCard {
                SettingsRow("接下来三次", if (upcoming.isEmpty()) "没有可执行的时间，请检查日期、星期或时区" else upcoming.joinToString("\n") { planTime(it, plan.zone) })
            }
            SettingsCaption("系统可能延后几分钟执行。需要审批时会等你处理，不会自动批准。")
        }
        val interval = plan.repeat != Repeat.INTERVAL || plan.intervalMinutes >= MIN_INTERVAL_MINUTES
        val ready = plan.title.isNotBlank() && plan.prompt.isNotBlank() && upcoming.isNotEmpty() && interval &&
            graph.threads.project(plan.project) != null && plan.goal?.valid != false && (!custom || plan.goal != null)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(close) { Text("取消") }
            TextButton({
                // 保存后只执行将来的时间，编辑旧计划不会立刻补跑。
                val saved = plan.copy(title = plan.title.trim(), enabled = true, paused = "", handled = System.currentTimeMillis())
                graph.tasks.store.edit { book -> book.copy(plans = book.plans.filterNot { it.id == saved.id } + saved) }
                close()
            }, enabled = ready) { Text("保存") }
        }
    }
}

@Composable
private fun PlanSwitch(title: String, note: String?, on: Boolean, change: (Boolean) -> Unit) =
    SettingsRow(title, note, { change(!on) }) { Switch(on, change) }

private fun planSources(graph: AppGraph, backend: AgentBackend): List<Pair<ModelSourceRef?, String>> {
    val rows = graph.agent.sourceOptions(backend)
    return if (rows.isEmpty()) emptyList() else listOf<Pair<ModelSourceRef?, String>>(null to "跟随当前设置") +
        rows.map { it to (if (it.source == ModelSource.OFFICIAL_LOGIN) "官方登录" else it.channelName ?: "服务商") }
}

private fun planModels(graph: AppGraph, plan: TaskPlan): List<Pair<String?, String>> =
    plan.source?.let { graph.agent.modelOptions(plan.backend, it) }.orEmpty()
