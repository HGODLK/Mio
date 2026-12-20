package com.mio.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.engine.EngineStatus
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.SpringReveal

internal fun hostFailure(engine: EngineStatus, timeout: Boolean): String? = when {
    engine.ready -> null
    engine.phase == "error" -> engine.error ?: "Agent 主机启动失败"
    timeout -> engine.error ?: "等待 Agent 主机就绪超时"
    else -> null
}

@Composable
internal fun HostNotice(graph: AppGraph, engine: EngineStatus) {
    val palette = LocalDeskPalette.current
    val switching by graph.features.switchingDirectory.collectAsState()
    val timeout by produceState(false, engine.ready, engine.phase == "error") {
        value = false
        if (!engine.ready && engine.phase != "error") {
            kotlinx.coroutines.delay(45000)
            value = true
        }
    }
    val failure = hostFailure(engine, timeout)
    val label = failure ?: if (switching) "正在切换工作区…" else "正在连接 Agent 主机…"
    val last = remember { mutableStateOf(label) }
    SideEffect { if (!engine.ready) last.value = label }
    SpringReveal(!engine.ready) {
        Column(Modifier.fillMaxWidth().background(if (failure == null) palette.low else palette.diffDelBg)
            .padding(horizontal = 18.dp, vertical = 8.dp)) {
            Text(if (engine.ready) last.value else label, color = palette.textSecondary, fontSize = DeskType.caption)
            if (failure != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactAction("重试") { graph.settings.startRuntime() }
                    CompactAction("查看日志") { graph.shell.openRuntimeLogs() }
                }
            }
        }
    }
}
