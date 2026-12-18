package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.DeskLayoutMode
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SendState
import com.deskone.state.WorkbenchTab
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.git.GitTreePopover
import com.deskone.theme.DeskType

@Composable
fun ChatPane(
    graph: AppGraph,
    mode: DeskLayoutMode,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val shellState by graph.shell.state.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val selectedThreadId by graph.threads.selectedThreadId.collectAsState()
    val projectId by graph.threads.selectedProjectId.collectAsState()
    val workspace by graph.workspace.state.collectAsState()
    val engine by graph.engine.status.collectAsState()
    val thread = threads.firstOrNull { it.id == selectedThreadId }
    val project = graph.threads.project(projectId) ?: graph.threads.currentProject()
    var draft by rememberSaveable(selectedThreadId) { mutableStateOf("") }
    var gitExpanded by remember { mutableStateOf(false) }
    var gitAnchor by remember { mutableStateOf(Rect.Zero) }

    Column(modifier.fillMaxSize().background(palette.base)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(mode.topBarHeight).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (mode.sidebarOverlay) {
                DeskIconButton(
                    icon = Icons.Rounded.Menu,
                    contentDescription = "打开侧栏",
                    onClick = { graph.shell.toggleSidebar() },
                )
                Spacer(Modifier.size(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = thread?.title ?: "新对话",
                    color = palette.textPrimary,
                    fontSize = DeskType.body,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = project.name,
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier.onGloballyPositioned { gitAnchor = it.boundsInWindow() },
            ) {
                DeskIconButton(
                    icon = Icons.Rounded.AccountTree,
                    contentDescription = "Git 变更树",
                    onClick = {
                        gitExpanded = !gitExpanded
                        if (gitExpanded) graph.workspace.refresh()
                    },
                    selected = gitExpanded,
                )
                if (!workspace.git.isClean && !gitExpanded) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 4.dp)
                            .size(6.dp)
                            .background(palette.claudeAccent, CircleShape),
                    )
                }
            }
            PanelButton(Icons.Rounded.FolderOpen, "文件", WorkbenchTab.CODE, shellState.workbenchOpen, shellState.activeTab) { graph.shell.togglePanel(it) }
            PanelButton(Icons.Rounded.Language, "浏览器", WorkbenchTab.BROWSER, shellState.workbenchOpen, shellState.activeTab) { graph.shell.togglePanel(it) }
            PanelButton(Icons.Rounded.Description, "文档", WorkbenchTab.OFFICE, shellState.workbenchOpen, shellState.activeTab) { graph.shell.togglePanel(it) }
            AnchoredPopup(
                expanded = gitExpanded,
                onDismiss = { gitExpanded = false },
                anchorBounds = gitAnchor,
                modifier = Modifier,
            ) {
                GitTreePopover(graph) { gitExpanded = false }
            }
        }
        DeskDivider()
        if (!engine.ready) {
            val reason = engine.error ?: engine.failureReason ?: "Agent 主机尚未就绪"
            Column(Modifier.fillMaxWidth().background(palette.diffDelBg).padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text("运行时没起来", color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = com.deskone.theme.DeskType.body)
                Text(reason, color = palette.textSecondary, fontSize = com.deskone.theme.DeskType.caption, lineHeight = 18.sp, maxLines = 12, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    CompactAction("重试") { graph.settings.startRuntime() }
                    CompactAction("查看日志") { graph.shell.openRuntimeLogs() }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (thread == null) {
                Text("正在准备对话线程…", color = palette.textMuted, fontSize = DeskType.detail, modifier = Modifier.align(Alignment.Center))
            } else if (thread.messages.isEmpty()) {
                WelcomePane(projectName = project.name)
            } else {
                ChatMessageList(
                    graph = graph,
                    thread = thread,
                    projectName = project.name,
                    onOpenFile = { path -> openWorkspaceFile(graph, path) },
                    onRevealFile = { path ->
                        graph.shell.selectTab(WorkbenchTab.CODE)
                        graph.workspace.openFile(path)
                    },
                    onEditUser = { content ->
                        val target = thread.messages.lastOrNull {
                            it.role == MessageRole.USER && it.content == content &&
                                (it.sendState == SendState.FAILED || it.sendState == SendState.UNKNOWN)
                        }
                        if (target != null) graph.threads.removeMessage(thread.id, target.id)
                        draft = content
                    },
                    onRegenerate = { content ->
                        if (content.isNotBlank() && !graph.agent.send(thread.id, content)) {
                            graph.shell.showToast("当前会话仍在处理，稍后再试")
                        }
                    },
                )
            }
        }
        if (thread != null) {
            ComposerPane(
                graph = graph,
                thread = thread,
                draft = draft,
                onDraftChange = { draft = it },
                onSend = { images ->
                    val text = draft.trim()
                    if (text.isNotEmpty() || images.isNotEmpty()) {
                        val accepted = graph.agent.send(thread.id, text, images)
                        if (accepted) draft = ""
                        accepted
                    } else false
                },
            )
            Spacer(Modifier.size(8.dp))
        }
    }
}

/** 消息里的工作区路径按文件类型进入对应工作台，避免 Office 文件只在代码区报二进制。 */
internal fun openWorkspaceFile(graph: AppGraph, path: String) {
    val ext = path.substringAfterLast('.', "").lowercase()
    val office = ext in setOf(
        "md", "markdown", "txt", "csv", "tsv", "xlsx", "xls", "docx", "doc", "pptx", "ppt", "pdf",
        "png", "jpg", "jpeg", "webp", "gif", "bmp",
    )
    if (office) {
        graph.shell.selectTab(WorkbenchTab.OFFICE)
        graph.office.openPath(path)
    } else {
        graph.shell.selectTab(WorkbenchTab.CODE)
        graph.workspace.openFile(path)
    }
}

@Composable
private fun CompactAction(label: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        label, color = palette.accent, fontSize = com.deskone.theme.DeskType.detail, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(palette.high).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** 顶栏上的面板按钮：点一下打开右侧对应页，再点一下收起。 */
@Composable
private fun PanelButton(
    icon: ImageVector,
    label: String,
    tab: WorkbenchTab,
    panelOpen: Boolean,
    activeTab: WorkbenchTab,
    onToggle: (WorkbenchTab) -> Unit,
) {
    DeskIconButton(
        icon = icon,
        contentDescription = if (panelOpen && activeTab == tab) "收起$label" else "打开$label",
        onClick = { onToggle(tab) },
        selected = panelOpen && activeTab == tab,
    )
}
