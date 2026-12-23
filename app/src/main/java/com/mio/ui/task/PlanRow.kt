package com.mio.ui.task

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mio.AppGraph
import com.mio.task.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.settings.SettingsReveal

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanRow(graph: AppGraph, plan: TaskPlan, project: String, onEdit: () -> Unit) {
    val palette = LocalDeskPalette.current
    var removing by remember(plan.id) { mutableStateOf(false) }
    val next = remember(plan) { if (plan.enabled) plan.times(maxOf(System.currentTimeMillis(), plan.handled), 1).firstOrNull() else null }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(plan.title, color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${planRule(plan)} · $project · ${plan.backend.label}", color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(when {
                    plan.paused.isNotBlank() -> "已暂停：${plan.paused}"
                    next != null -> "下次 ${planTime(next, plan.zone)}"
                    plan.repeat == Repeat.ONCE && !plan.enabled -> "已执行或已停用"
                    else -> "已停用"
                }, color = if (plan.paused.isNotBlank()) palette.approval else palette.textSecondary, fontSize = DeskType.caption)
            }
            Switch(plan.enabled, { on ->
                // 重新启用只等将来的时间，不补跑停用期间的。
                if (on && plan.times(System.currentTimeMillis(), 1).isEmpty()) onEdit()
                else graph.tasks.store.updatePlan(plan.id) { it.copy(enabled = on, paused = "", handled = System.currentTimeMillis()) }
            })
        }
        FlowRow(Modifier.offset(x = (-10).dp)) {
            TaskAction("立即运行") {
                val reason = graph.plans.broken(plan)
                if (reason != null) graph.shell.showToast(reason)
                else graph.tasks.enqueue(TaskRun(plan.project, plan.thread, plan.backend, plan.title, plan.prompt, plan.goal, plan.id, null, plan.readOnly))
            }
            TaskAction("编辑", palette.textSecondary, onClick = onEdit)
            TaskAction(if (removing) "确认删除" else "删除", palette.danger) {
                if (!removing) removing = true
                else graph.tasks.store.edit { book -> book.copy(plans = book.plans.filterNot { it.id == plan.id }) }
            }
            if (removing) TaskAction("取消", palette.textSecondary) { removing = false }
        }
    }
}

/** 未允许准时唤醒时，系统可能延后执行，且可能不许在后台启动。 */
@Composable
internal fun ExactWakeRow(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(graph.plans.exactAllowed) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = graph.plans.exactAllowed
        if (now != allowed) { allowed = now; graph.plans.refresh() }
    }
    SettingsReveal(!allowed) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.accentSoft).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("未允许准时唤醒，计划可能延后，也可能需要点按通知才能开始。", Modifier.weight(1f), color = palette.textSecondary, fontSize = DeskType.caption)
            TaskAction("去允许") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)))
                }.onFailure { graph.shell.showToast("无法打开系统设置，请在应用信息中允许“闹钟和提醒”") }
            }
        }
    }
}
