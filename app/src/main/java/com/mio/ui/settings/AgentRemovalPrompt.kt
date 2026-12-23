package com.mio.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.ui.components.GlassPrompt

/** 卸载前说明影响；卸载正在使用的 Agent 时在同一窗口选好替代项，切换成功后才卸载。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentRemovalPrompt(graph: AppGraph, backend: AgentBackend, dismiss: () -> Unit) {
    val active by graph.settings.agentBackend.collectAsState()
    val snapshot by graph.agent.snapshot.collectAsState()
    val running by graph.agent.runningThreads.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val inUse = remember { active == backend }
    val options = AgentBackend.entries.filter { item ->
        item != backend && item != AgentBackend.NONE && snapshot.backends.any { it.id == item.wire && it.installed && !it.stale }
    }
    var choice by remember { mutableStateOf<AgentBackend?>(null) }
    val target = choice?.takeIf { it in options } ?: options.firstOrNull()
    val tasks = threads.filter { it.id in running && it.backend == backend }
    GlassPrompt(onDismissRequest = dismiss,
        title = { Text("卸载 ${backend.label}？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("只删除程序，登录信息和对话记录会保留，之后可以重新下载。")
                if (tasks.isNotEmpty()) Text("将停止 ${tasks.size} 个正在运行的任务：" +
                    tasks.take(3).joinToString("、") { it.title } + if (tasks.size > 3) " 等" else "")
                if (inUse && options.isEmpty()) Text("没有其他已安装的 Agent。请先关闭此窗口，在本页下载另一个 Agent，再卸载当前的。")
                if (inUse && options.isNotEmpty()) {
                    Text("正在使用，选择要切换到的 Agent：")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.forEach { item -> SettingsChoice(item.label, item == target, { choice = item }) }
                    }
                }
            }
        },
        dismissButton = { close -> TextButton(close) { Text(if (inUse && options.isEmpty()) "知道了" else "取消") } },
        confirmButton = { close ->
            if (!inUse || target != null) TextButton({
                close()
                if (!inUse) graph.agent.uninstallBackend(backend.wire)
                else if (target != null) {
                    val threadId = graph.threads.selectedThreadId.value
                    graph.agent.switchBackend(threadId, target) {
                        graph.settings.selectAgentBackend(target)
                        graph.threads.switchBackend(threadId, target)
                        graph.agent.uninstallBackend(backend.wire)
                    }
                }
            }) { Text(if (inUse) "切换并卸载" else "卸载") }
        })
}
