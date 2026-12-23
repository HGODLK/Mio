package com.mio.ui.exit

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mio.AppGraph
import com.mio.state.exit.ExitStage
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskModalDialog
import com.mio.ui.settings.SettingsStateSwitch

private const val SCHEDULE_NOTE = "定时任务将暂停，重新打开 Mio 后恢复。"

/** 主动退出的确认、等待、进度与重试。同一个窗口内切换内容，不重复入场。 */
@Composable
internal fun ExitDialog(graph: AppGraph) {
    val stage by graph.exit.stage.collectAsState()
    val activity = LocalContext.current as? Activity
    LaunchedEffect(stage) { if (stage == ExitStage.Done) activity?.finishAndRemoveTask() }
    if (stage == ExitStage.Idle) return
    // 只有还能取消的阶段才响应返回键和点击空白处。
    val cancellable = stage is ExitStage.Confirm || stage is ExitStage.Waiting
    DeskModalDialog(
        onDismissRequest = { graph.exit.cancel() },
        modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(.94f),
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = cancellable, dismissOnClickOutside = cancellable),
        dismissible = cancellable,
    ) { close ->
        SettingsStateSwitch(stage::class, label = "退出阶段") { kind ->
            // 离场内容保留它自己那一阶段的数据，不跟着新阶段变化。
            val shown = remember { stage }
            val current = if (stage::class == kind) stage else shown
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { ExitContent(graph, current, close) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.ExitContent(graph: AppGraph, stage: ExitStage, close: () -> Unit) {
    val palette = LocalDeskPalette.current
    @Composable fun title(text: String) = Text(text, color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
    @Composable fun note(text: String) = Text(text, color = palette.textSecondary, fontSize = DeskType.detail)
    @Composable fun actions(content: @Composable () -> Unit) =
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { content() }
    when (stage) {
        is ExitStage.Confirm -> {
            title("退出 Mio？")
            Column(Modifier.weight(1f, fill = false).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stage.impact.active.isNotEmpty()) {
                    note("退出会停止：")
                    stage.impact.active.forEach { Text("· $it", color = palette.textPrimary, fontSize = DeskType.detail) }
                }
                if (stage.impact.unsaved.isNotEmpty()) {
                    note("尚未保存的文件：")
                    stage.impact.unsaved.forEach { Text("· $it", color = palette.textPrimary, fontSize = DeskType.detail) }
                    note("保留草稿不会写入文件，下次打开时恢复到编辑器。文件已被外部修改时无法直接保存。")
                }
                note(SCHEDULE_NOTE)
            }
            actions {
                TextButton(close) { Text("取消") }
                if (stage.impact.unsaved.isNotEmpty()) {
                    TextButton({ graph.exit.confirm(save = false) }) { Text("保留草稿并退出") }
                    TextButton({ graph.exit.confirm(save = true) }) { Text("保存并退出") }
                } else TextButton({ graph.exit.confirm(save = false) }) { Text("停止并退出", color = palette.danger) }
            }
        }
        is ExitStage.Waiting -> {
            title("正在等待")
            Progress(stage.reason)
            actions { TextButton(close) { Text("取消退出") } }
        }
        is ExitStage.Stopping -> {
            title("正在退出 Mio")
            Progress(stage.step)
            note(SCHEDULE_NOTE)
        }
        is ExitStage.Failed -> {
            title("还有内容没有停止")
            stage.remaining.forEach { Text("· $it", color = palette.textPrimary, fontSize = DeskType.detail) }
            actions {
                TextButton({ graph.exit.cancel() }) { Text("留在 Mio") }
                TextButton(graph.exit::retry) { Text("重试") }
            }
        }
        ExitStage.Done, ExitStage.Idle -> title("已退出")
    }
}

@Composable
private fun Progress(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), color = LocalDeskPalette.current.accent, strokeWidth = 2.dp)
        Text(text, color = LocalDeskPalette.current.textPrimary, fontSize = DeskType.body)
    }
}
