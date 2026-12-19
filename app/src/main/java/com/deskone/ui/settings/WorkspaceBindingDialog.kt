package com.deskone.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.Project
import com.deskone.core.model.branchDraft
import com.deskone.state.canRebind
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.ChatDraftMemory
import com.deskone.ui.components.DeskModalDialog

@Composable
internal fun LocalWorkspaceForm(graph: AppGraph, onCreated: (Project) -> Unit) {
    val engine by graph.engine.status.collectAsState()
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun create() {
        if (!engine.ready || name.isBlank()) return
        runCatching { graph.workspaceManager.addLocal(name) }
            .onSuccess(onCreated)
            .onFailure { error = it.message }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsField("新工作区名称", name, { name = it.take(60); error = null },
            Modifier.weight(1f).onPreviewKeyEvent {
                if (it.key != Key.Enter) false else {
                    if (it.type == KeyEventType.KeyUp) create()
                    true
                }
            })
        SettingsChoice("新建工作区", true, ::create, enabled = engine.ready && name.isNotBlank())
    }
    val hint = if (!engine.ready) "运行环境就绪后即可创建本地目录" else error
    if (hint != null) Text(hint, color = LocalDeskPalette.current.approval, fontSize = DeskType.caption)
}

@Composable
internal fun WorkspaceBindingDialog(graph: AppGraph, threadId: String, dismiss: () -> Unit, navigate: () -> Unit) {
    val projects by graph.threads.projects.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val source = threads.find { it.id == threadId } ?: return
    val palette = LocalDeskPalette.current
    val move = source.canRebind()
    fun bind(project: Project) {
        if (move) {
            if (!graph.threads.bindDraft(threadId, project.id)) {
                graph.shell.showToast("会话状态已变化，请重新绑定")
                return
            }
        } else {
            val draft = source.messages.lastOrNull()?.let { branchDraft(source.messages, it.id) }
            val target = graph.threads.newInProject(project.id, source.backend)
            graph.threads.renameThread(target.id, "分叉 · " + source.title.removePrefix("分叉 · "))
            ChatDraftMemory.put(target.id, draft ?: ChatDraftMemory.get(threadId))
            graph.shell.showToast("已在目标工作区创建对话，未发送")
        }
        dismiss()
        navigate()
        graph.shell.focusComposer()
    }
    DeskModalDialog(dismiss, Modifier.widthIn(max = 540.dp).fillMaxWidth(0.92f)) { close ->
        Text(if (move) "绑定工作区" else "在其他工作区继续", color = palette.textPrimary, fontSize = DeskType.title)
        Text(if (move) "将此对话和文字草稿移到目标工作区。"
            else "原会话保留在原目录。新对话引用最近的正文作为草稿，不复制文件和工具记录。",
            color = palette.textSecondary, fontSize = DeskType.detail)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            projects.forEach { project ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(project.name, Modifier.weight(1f), color = palette.textPrimary,
                        fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val same = project.id == source.projectId
                    SettingsChoice(if (same) "已绑定" else if (move) "绑定" else "分叉到这里",
                        same, { bind(project) }, enabled = !same)
                }
            }
        }
        LocalWorkspaceForm(graph, ::bind)
        SettingsChoice("取消", false, close)
    }
}
