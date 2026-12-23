package com.mio.ui.task

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.ChatThread
import com.mio.motion.deskTween
import com.mio.task.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import kotlinx.coroutines.flow.MutableStateFlow

/** 正在编辑完成条件的会话。 */
internal object GoalEditing { val thread = MutableStateFlow<String?>(null) }

/** 输入框上方：发送前显示将使用的条件，发送后显示这次任务的进展。 */
@Composable
internal fun GoalBar(graph: AppGraph, thread: ChatThread) {
    val editing by GoalEditing.thread.collectAsState()
    val drafts by GoalDrafts.state.collectAsState()
    val book by graph.tasks.store.state.collectAsState()
    val goal = drafts[thread.id]
    val run = book.runs.firstOrNull { it.thread == thread.id && it.goal != null && !it.state.ended }
    // 收起动画期间保留最后一次内容，避免高度瞬间塌掉。
    val retained = remember(thread.id) { mutableStateOf<Pair<TaskGoal?, TaskRun?>?>(null) }
    val now = if (goal != null || run != null) goal to run else null
    if (now != null) SideEffect { retained.value = now }
    val palette = LocalDeskPalette.current
    val shape = RoundedCornerShape(16.dp)
    AnimatedVisibility(now != null,
        enter = expandVertically(deskTween(240), expandFrom = Alignment.Bottom) + fadeIn(deskTween(180)),
        exit = shrinkVertically(deskTween(200), shrinkTowards = Alignment.Bottom) + fadeOut(deskTween(150))) {
        val (draft, active) = now ?: retained.value ?: return@AnimatedVisibility
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp).clip(shape).background(palette.base)
            .border(1.dp, palette.subtle, shape).clickable(now != null) {
                if (draft != null) GoalEditing.thread.value = thread.id else active?.let { TaskNavigation.open(graph, it.id) }
            }.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (draft != null) Text("发送后按条件检查 · ${if (draft.autoFix) "最多修复 ${draft.maxFixes} 次" else "不自动修复"} · 限 ${draft.minutes} 分钟",
                    color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else active?.let { RunBadge(it.state) }
                Text((draft ?: active?.goal)?.summary.orEmpty(), color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (draft != null) TaskAction("移除", palette.textMuted) { GoalDrafts.put(thread.id, null) }
            else TaskAction("查看") { active?.let { TaskNavigation.open(graph, it.id) } }
        }
    }
    if (editing == thread.id) GoalEditor(graph, thread.projectId, goal, { GoalEditing.thread.value = null }) { GoalDrafts.put(thread.id, it) }
}
