package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.state.canRebind
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

/** 绑定方式：可重绑草稿直接移动，已连接/已有内容的会话只走后端原生分叉。 */
internal enum class WorkspaceBindMode { MOVE, BRANCH }

internal fun workspaceBindMode(thread: ChatThread): WorkspaceBindMode =
    if (thread.canRebind()) WorkspaceBindMode.MOVE else WorkspaceBindMode.BRANCH

/**
 * 把会话绑定/分叉到目标工作区，供侧栏内部绑定页与对话拖拽共用。
 * 返回 true 表示已发起（或完成）绑定；false 表示当前会话状态已变化，需要用户重试。
 */
internal fun bindThreadToWorkspace(graph: AppGraph, thread: ChatThread, project: Project): Boolean {
    if (project.id == thread.projectId) return false
    return when (workspaceBindMode(thread)) {
        WorkspaceBindMode.MOVE -> {
            val bound = graph.threads.bindDraft(thread.id, project.id)
            if (!bound) graph.shell.showToast("会话状态已变化，请重新绑定")
            bound
        }
        WorkspaceBindMode.BRANCH -> {
            graph.agent.branchToProject(thread.id, project.id, graph.shell::showToast)
            true
        }
    }
}

/**
 * 工作区绑定内容：列出现有工作区并显示移动/分叉规则，另可直接创建未命名工作区并绑定；
 * 作为侧栏内部页使用，无弹窗；[onDone] 在绑定流程发起后调用。
 */
@Composable
internal fun WorkspaceBindingPanel(
    graph: AppGraph,
    threadId: String,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    onDone: () -> Unit = {},
) {
    val palette = LocalDeskPalette.current
    val projects by graph.threads.projects.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val engine by graph.engine.status.collectAsState()
    val source = threads.find { it.id == threadId }
    if (source == null) {
        Text(
            "会话不存在或已移除",
            color = palette.textMuted,
            fontSize = DeskType.detail,
            modifier = modifier.fillMaxWidth().padding(12.dp),
        )
        return
    }
    val move = workspaceBindMode(source) == WorkspaceBindMode.MOVE
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(scrollState).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (move) "将此对话和文字草稿移到目标工作区。"
            else "原会话保留在原目录。新对话由后端原生分叉保留全部消息，不复制工作区文件。",
            color = palette.textSecondary,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
        projects.forEach { project ->
            val same = project.id == source.projectId
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        project.name,
                        color = palette.textPrimary,
                        fontSize = DeskType.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            same -> "当前所在工作区"
                            move -> "移动到此工作区"
                            else -> "通过原生分叉在此继续"
                        },
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SettingsChoice(
                    if (same) "已绑定" else if (move) "绑定" else "分叉到这里",
                    same,
                    {
                        if (bindThreadToWorkspace(graph, source, project)) onDone()
                    },
                    enabled = !same,
                )
            }
        }
        SettingsChoice(
            "新建未命名工作区并绑定",
            false,
            {
                val created = createUnnamedLocalWorkspace(graph)
                created
                    .onSuccess { project ->
                        graph.threads.selectProject(project.id)
                        if (bindThreadToWorkspace(graph, source, project)) onDone()
                    }
                    .onFailure { graph.shell.showToast(it.message ?: "无法创建工作区") }
            },
            enabled = engine.ready,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!engine.ready) {
            Text("运行环境就绪后即可创建本地工作区", color = palette.textMuted, fontSize = DeskType.caption)
        }
    }
}
