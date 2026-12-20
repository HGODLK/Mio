package com.deskone.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.deskone.AppGraph
import com.deskone.core.model.Project
import com.deskone.ui.components.GlassPrompt
import com.deskone.theme.LocalDeskPalette

private enum class DeleteStep { Choose, Confirm }

@Composable
internal fun WorkspaceDeleteAction(graph: AppGraph, project: Project, noLiveThreads: Boolean) {
    var step by remember(project.id) { mutableStateOf<DeleteStep?>(null) }
    SettingsChoice("删除工作区", false, { step = DeleteStep.Choose }, Modifier.fillMaxWidth())
    val current = step ?: return
    val threads by graph.threads.threads.collectAsState()
    val count = threads.count { it.projectId == project.id }
    val confirm = current == DeleteStep.Confirm
    fun finish(keep: Boolean) {
        step = null
        graph.workspaceManager.deleteWorkspace(project.id, keep, graph.agent)
    }
    GlassPrompt(
        onDismissRequest = { step = null },
        title = { Text(if (confirm) "确认删除全部会话？" else "删除工作区「${project.name}」？") },
        text = {
            Text(when {
                confirm -> "将删除本地 $count 条会话记录，包括归档会话。此操作无法撤销，原目录文件保留。"
                noLiveThreads && count == 0 -> "仅删除工作区记录，保留原目录文件。"
                else -> "共 $count 条会话（含归档）。运行中的任务会停止，原目录文件保留。"
            })
        },
        dismissButton = { close -> TextButton(close) { Text("取消") } },
        confirmButton = { close ->
            if (!confirm && count > 0) {
                TextButton({ step = DeleteStep.Confirm }) { Text("全部删除", color = LocalDeskPalette.current.danger) }
            }
            TextButton({ close(); finish(!confirm) }) {
                Text(if (confirm) "确认删除" else if (count > 0) "移入默认工作区" else "删除工作区")
            }
        },
    )
}
