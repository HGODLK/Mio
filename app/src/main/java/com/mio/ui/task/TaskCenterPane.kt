package com.mio.ui.task

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.motion.retainedSwitch
import com.mio.task.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.sidebar.SidebarTask
import com.mio.ui.sidebar.SidebarTaskRow
import com.mio.ui.sidebar.activeTaskThreads
import com.mio.ui.workbench.WindowChip

/** 任务中心：侧栏页与独立窗口共用同一内容和同一份记录。 */
@Composable
internal fun TaskCenterPane(graph: AppGraph, modifier: Modifier = Modifier, onOpenThread: (ChatThread) -> Unit) {
    val palette = LocalDeskPalette.current
    val book by graph.tasks.store.state.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val running = activeTaskThreads(graph)
    val items = remember(book.runs, threads, running) { taskItems(book.runs, threads, running) }
    var section by rememberSaveable { mutableStateOf(TaskSection.ACTIVE) }
    var filter by remember { mutableStateOf(TaskFilter()) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TaskPlan?>(null) }
    val target by TaskNavigation.run.collectAsState()
    val lists = TaskSection.entries.associateWith { key(it) { rememberLazyListState() } }
    val inSection = items.filter { it.section == section }
    val shown = inSection.filtered(filter)

    // 首次进入时，有待处理事项就先显示它们。
    LaunchedEffect(Unit) { if (target == null && items.any { it.section == TaskSection.ATTENTION }) section = TaskSection.ATTENTION }
    val compose by TaskNavigation.compose.collectAsState()
    LaunchedEffect(compose) {
        if (compose) { section = TaskSection.PLANS; editing = newPlan(graph); TaskNavigation.compose.value = false }
    }
    LaunchedEffect(target) {
        val id = target ?: return@LaunchedEffect
        val item = items.find { it.run?.id == id }
        if (item != null) {
            filter = TaskFilter()
            section = item.section
            opened = item.key
            val index = items.filter { it.section == item.section }.indexOf(item)
            withFrameNanos { }
            lists.getValue(item.section).scrollToItem(index.coerceAtLeast(0))
        }
        TaskNavigation.run.value = null
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TaskSection.entries.forEach { item ->
                val count = when (item) {
                    TaskSection.PLANS -> book.plans.size
                    TaskSection.HISTORY -> 0
                    else -> items.count { it.section == item }
                }
                WindowChip(if (count > 0) "${item.label} $count" else item.label, item == section) {
                    section = item
                    filter = filter.copy(state = null)
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TaskPick("项目", listOf<Pair<String?, String>>(null to "全部") + projects.filterNot { it.browserOnly }.map { it.id to it.name }, filter.project) { filter = filter.copy(project = it) }
            TaskPick("Agent", listOf<Pair<AgentBackend?, String>>(null to "全部") + AgentBackend.entries.filter { it != AgentBackend.NONE }.map { it to it.label }, filter.backend) { filter = filter.copy(backend = it) }
            if (section != TaskSection.PLANS) TaskPick("状态", listOf<Pair<String?, String>>(null to "全部") + inSection.map { it.stateLabel }.distinct().map { it to it }, filter.state) { filter = filter.copy(state = it) }
            if (filter != TaskFilter()) TaskAction("清除") { filter = TaskFilter() }
            if (section == TaskSection.PLANS) TaskAction("新建计划") { editing = newPlan(graph) }
        }
        val order = section.ordinal
        val previous = remember { mutableIntStateOf(order) }
        val direction = remember(section) { order.compareTo(previous.intValue) }
        SideEffect { previous.intValue = order }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().retainedSwitch(section, direction = direction), lists.getValue(section),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (section == TaskSection.PLANS) {
                val plans = book.plans.filter { (filter.project == null || it.project == filter.project) && (filter.backend == null || it.backend == filter.backend) }
                if (plans.any { it.enabled }) item("wake") { ExactWakeRow(graph) }
                if (plans.isEmpty()) item("empty") { TaskHint("还没有计划。可以新建一次、每天、每周或按间隔执行的任务。") }
                items(plans, key = { it.id }) { plan -> PlanRow(graph, plan, projects.find { it.id == plan.project }?.name ?: "项目不可用") { editing = plan } }
            } else {
                if (shown.isEmpty()) item("empty") {
                    TaskHint(when {
                        inSection.isNotEmpty() -> "没有符合筛选的任务"
                        section == TaskSection.ATTENTION -> "没有需要处理的任务"
                        section == TaskSection.ACTIVE -> "没有进行中的任务"
                        else -> "还没有历史任务"
                    })
                }
                items(shown, key = { it.key }) { item ->
                    val run = item.run
                    if (run != null) RunRow(graph, item, run, projects.find { it.id == item.project }?.name ?: "项目不可用", opened == item.key,
                        { opened = if (opened == item.key) null else item.key }, threads.find { it.id == run.thread }, onOpenThread)
                    else item.task?.let { task -> SidebarTaskRow(graph, SidebarTask(task.thread, task)) {
                        graph.agent.selectSubagent(task.thread.id, null)
                        onOpenThread(task.thread)
                    } }
                }
            }
        }
    }
    editing?.let { plan -> PlanEditor(graph, plan) { editing = null } }
}

@Composable
private fun TaskHint(text: String) {
    Text(text, Modifier.padding(horizontal = 4.dp, vertical = 12.dp), color = LocalDeskPalette.current.textMuted, fontSize = DeskType.detail)
}
