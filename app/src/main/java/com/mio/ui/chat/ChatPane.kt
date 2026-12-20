package com.mio.ui.chat

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

import com.mio.motion.conversationMotion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.core.model.DeskLayoutMode
import com.mio.core.model.DeskRatio
import com.mio.core.model.MessageRole
import com.mio.core.model.SendState
import com.mio.data.workspace.OfficeFileTypes
import com.mio.state.WorkbenchTab
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.DeskBackdropGlass
import com.mio.ui.components.DeskDivider
import com.mio.ui.components.DeskIconButton
import com.mio.ui.git.GitTreePopover
import com.mio.theme.DeskType

@Composable
fun ChatPane(
    graph: AppGraph,
    mode: DeskLayoutMode,
    modifier: Modifier = Modifier,
    dragHandle: Modifier = Modifier,
    showMaximize: Boolean = false,
) {
    val palette = LocalDeskPalette.current
    val shellState by graph.shell.state.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val selectedThreadId by graph.threads.selectedThreadId.collectAsState()
    val projectId by graph.threads.selectedProjectId.collectAsState()
    val workspace by graph.workspace.state.collectAsState()
    val engine by graph.engine.status.collectAsState()
    val thread = threads.firstOrNull { it.id == selectedThreadId }
    val editSession by graph.agent.editing.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val project = projects.find { it.id == projectId } ?: graph.threads.currentProject()
    var draft by remember(selectedThreadId) { mutableStateOf(ChatDraftMemory.get(selectedThreadId.orEmpty())) }
    var gitExpanded by remember { mutableStateOf(false) }
    var gitAnchor by remember { mutableStateOf(Rect.Zero) }
    val backdrop = rememberGraphicsLayer()
    var backdropBounds by remember { mutableStateOf(Rect.Zero) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var composerHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val light = palette.base.luminance() > 0.5f
    val rewinding = editSession?.let { it.threadId == selectedThreadId && it.busy } == true
    val revision = remember(selectedThreadId) { longArrayOf(0L) }
    val emptyDuringRewind = rewinding && thread?.messages?.isEmpty() == true
    val epoch = remember(selectedThreadId, emptyDuringRewind) {
        revision[0] + if (emptyDuringRewind) 1L else 0L
    }
    androidx.compose.runtime.SideEffect { revision[0] = epoch }
    val topOverlayPadding = with(density) { headerHeightPx.toDp() }.coerceAtLeast(mode.topBarHeight) + 12.dp
    val mailboxes by graph.agent.childMessages.state.collectAsState()
    val subagentStates by graph.agent.subagents.states.collectAsState()
    val subagentState = subagentStates[selectedThreadId]
    val selectedSubagent = subagentState?.selectedItem
    var positioned by remember(selectedThreadId, selectedSubagent?.agentId) { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = selectedSubagent != null && !shellState.sidebarOpen && !shellState.settingsOpen) {
        graph.agent.selectSubagent(selectedThreadId, null)
    }
    val childTarget = selectedSubagent?.let { com.mio.state.ChildTarget(selectedThreadId, it.agentId) }
    val mailbox = mailboxes[childTarget]
    val bottomOverlayPadding = with(density) { composerHeightPx.toDp() }.coerceAtLeast(if (thread != null) 104.dp else 24.dp) + 16.dp

    LaunchedEffect(selectedThreadId) {
        val previous = graph.agent.editing.value
        graph.agent.cancelEditingOutside(selectedThreadId)
        if (previous != null && !previous.busy && previous.threadId != selectedThreadId) ChatDraftMemory.put(previous.threadId, "")
    }
    // 开始原地编辑或回退失败恢复时，把输入框同步为该会话保存的编辑草稿；用户继续输入不会被覆盖。
    LaunchedEffect(editSession) {
        val session = editSession ?: return@LaunchedEffect
        if (!session.busy && session.threadId == selectedThreadId) {
            draft = session.text
            ChatDraftMemory.put(session.threadId, session.text)
            graph.shell.focusComposer()
        }
    }

    Box(modifier.fillMaxSize().background(palette.base)) {
        val chatBottom = remember { { backdropBounds.bottom - composerHeightPx } }
        androidx.compose.runtime.CompositionLocalProvider(LocalChatBottom provides chatBottom) {
            // 底层真实聊天内容：录进 backdrop 图层，供悬浮顶栏与悬浮输入框实时模糊采样。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { backdropBounds = it.boundsInRoot() }
                    .drawWithContent {
                        backdrop.record { this@drawWithContent.drawContent() }
                        drawLayer(backdrop)
                    }
                    .conversationMotion(projectId, selectedThreadId, selectedSubagent?.agentId,
                        revision = epoch, ready = !rewinding && thread != null &&
                            (selectedSubagent != null || thread.messages.isEmpty() || positioned) && (selectedSubagent == null || subagentState.detail?.let {
                            it.liveMessages.isNotEmpty() || it.historyLoaded || it.historyError != null
                        } == true),
                    ),
            ) {
                if (thread == null) {
                    Text("正在准备对话线程…", color = palette.textMuted, fontSize = DeskType.detail, modifier = Modifier.align(Alignment.Center))
                } else if (selectedSubagent != null) {
                    SubagentConversation(
                        graph = graph,
                        thread = thread,
                        state = subagentState,
                        topPadding = topOverlayPadding,
                        bottomPadding = bottomOverlayPadding,
                    )
                } else if (thread.messages.isEmpty()) {
                    WelcomePane(projectName = project.name)
                } else {
                    val context = LocalContext.current
                    val scope = rememberCoroutineScope()
                    ChatMessageList(
                        onPositioned = { positioned = true },
                        graph = graph,
                        thread = thread,
                        projectName = project.name,
                        topPadding = topOverlayPadding,
                        bottomPadding = bottomOverlayPadding,
                        onOpenFile = { path ->
                            if (PhoneDownload.relative(path) != null) {
                                scope.launch { PhoneDownload.open(context, graph, path) }
                            } else openWorkspaceFile(graph, path)
                        },
                        onRevealFile = { path ->
                            graph.shell.selectTab(WorkbenchTab.CODE)
                            graph.fileBrowser.follow(false)
                            graph.workspace.openFile(path)
                        },
                        onEditUser = { content ->
                            val target = thread.messages.lastOrNull {
                                it.role == MessageRole.USER && it.content == content &&
                                    (it.sendState == SendState.FAILED || it.sendState == SendState.UNKNOWN)
                            }
                            if (target != null) graph.threads.removeMessage(thread.id, target.id)
                            draft = content
                            ChatDraftMemory.put(thread.id, content)
                        },
                    )
                }
            }

        }

        // 悬浮毛玻璃顶栏：向上滚动的消息从下方柔和透出。
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .onSizeChanged { headerHeightPx = it.height },
        ) {
            DeskBackdropGlass(
                backdropLayer = backdrop,
                backdropBounds = { backdropBounds },
                modifier = Modifier.fillMaxWidth(),
                shape = RectangleShape,
                containerColor = if (light) Color.White.copy(alpha = 0.72f) else palette.base.copy(alpha = 0.76f),
                fallbackColor = palette.base,
                border = null,
                priority = 4,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val compactTools = maxWidth < 610.dp
                        Row(
                            modifier = Modifier.fillMaxWidth().height(mode.topBarHeight).padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DeskIconButton(
                                icon = Icons.Rounded.Menu,
                                contentDescription = "打开侧栏",
                                onClick = { graph.shell.toggleSidebar() },
                            )
                            Spacer(Modifier.size(4.dp))
                            Column(Modifier.weight(1f).then(dragHandle)) {
                                if (thread != null) {
                                    SubagentTopBar(graph, thread, mode.ratio == DeskRatio.PHONE, Modifier.fillMaxWidth())
                                } else {
                                    Text("新对话", color = palette.textPrimary, fontSize = DeskType.body)
                                }
                            }
                            DeskIconButton(Icons.Rounded.Search, "命令与会话 · Ctrl K", { graph.shell.setCommands(true) })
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
                            if (compactTools) {
                                CompactWorkbenchMenu(graph, shellState.panes, shellState.terminalOpen)
                            } else {
                                PanelButton(Icons.Rounded.FolderOpen, "文件", WorkbenchTab.CODE, WorkbenchTab.CODE in shellState.panes, WorkbenchTab.CODE) { graph.shell.togglePanel(it) }
                                PanelButton(Icons.Rounded.Language, "浏览器", WorkbenchTab.BROWSER, WorkbenchTab.BROWSER in shellState.panes, WorkbenchTab.BROWSER) { graph.shell.togglePanel(it) }
                                PanelButton(Icons.Rounded.Description, "文档", WorkbenchTab.DOCUMENTS, WorkbenchTab.DOCUMENTS in shellState.panes, WorkbenchTab.DOCUMENTS) { graph.shell.togglePanel(it) }
                                PanelButton(Icons.Rounded.TableChart, "Office", WorkbenchTab.OFFICE, WorkbenchTab.OFFICE in shellState.panes, WorkbenchTab.OFFICE) { graph.shell.togglePanel(it) }
                                DeskIconButton(Icons.Rounded.Usb, "设备", { graph.agent.usb.visible.value = true })
                                DeskIconButton(Icons.Rounded.Terminal, "终端", { graph.shell.toggleTerminalPanel() }, selected = shellState.terminalOpen)
                            }
                            if (showMaximize) {
                                val full = shellState.maximizedPane == WorkbenchTab.CHAT
                                DeskIconButton(if (full) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                    if (full) "还原窗口" else "最大化窗口", { graph.shell.toggleMaximized(WorkbenchTab.CHAT) })
                            }
                            AnchoredPopup(
                                expanded = gitExpanded,
                                onDismiss = { gitExpanded = false },
                                anchorBounds = gitAnchor,
                                modifier = Modifier,
                            ) {
                                com.mio.ui.components.WindowGlass(shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
                                    GitTreePopover(graph) { gitExpanded = false }
                                }
                            }
                        }
                    }
                    DeskDivider(color = palette.subtle.copy(alpha = 0.6f))
                }
            }
            com.mio.ui.components.SpringReveal(!engine.ready) {
                val reason = engine.error ?: engine.failureReason ?: "Agent 主机尚未就绪"
                Column(Modifier.fillMaxWidth().background(palette.diffDelBg).padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Text("运行时没起来", color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = com.mio.theme.DeskType.body)
                    Text(reason, color = palette.textSecondary, fontSize = com.mio.theme.DeskType.caption, lineHeight = 18.sp, maxLines = 12, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        CompactAction("重试") { graph.settings.startRuntime() }
                        CompactAction("查看日志") { graph.shell.openRuntimeLogs() }
                    }
                }
            }
        }

        // 主子对话共用同一输入框，切换时保持焦点与键盘。
        if (thread != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .onSizeChanged { composerHeightPx = it.height }
                    .padding(bottom = 12.dp),
            ) {
                AgentComposerGate(graph, thread) { locked ->
                    if (thread.isDraft) DraftWorkspace(graph, thread, project.name)
                    ComposerPane(
                        locked = locked,
                        graph = graph,
                        thread = thread,
                        draft = if (childTarget == null) draft else mailbox?.draft.orEmpty(),
                        child = selectedSubagent,
                        childSending = mailbox?.busy == true,
                        onDraftChange = {
                            if (childTarget != null) graph.agent.childMessages.edit(childTarget, it)
                            else { draft = it; ChatDraftMemory.put(thread.id, it) }
                        },
                        onCancelEdit = {
                            graph.agent.cancelEdit(thread.id)
                            draft = ""
                            ChatDraftMemory.put(thread.id, "")
                        },
                        onSend = { images ->
                            if (childTarget != null) return@ComposerPane graph.agent.childMessages.send(childTarget)
                            val edit = editSession?.takeIf { it.threadId == thread.id }
                            if (edit != null) {
                                val text = draft.trim()
                                if (text.isEmpty() && images.isEmpty() && edit.imageIds.isEmpty()) return@ComposerPane false
                                val accepted = graph.agent.sendEdited(thread.id, text, images, graph.shell::showToast)
                                if (accepted) { draft = ""; ChatDraftMemory.put(thread.id, "") }
                                accepted
                            } else {
                                val text = draft.trim()
                                if (text.isNotEmpty() || images.isNotEmpty()) {
                                    val accepted = graph.agent.send(thread.id, text, images)
                                    if (accepted && thread.messages.isEmpty()) {
                                        graph.threads.thread(thread.id)?.messages?.firstOrNull()?.let { ChatAnimationMemory.expectFirst(thread.id, it.id) }
                                    }
                                    if (accepted) { draft = ""; ChatDraftMemory.put(thread.id, "") }
                                    accepted
                                } else false
                            }
                        },
                        backdropLayer = backdrop,
                        backdropBounds = { backdropBounds },
                    )
                }
            }
        }
    }
}

/**
 * 消息里的工作区路径按文件类型进入对应工作台：文档 / 图片 / 音频 / 视频等由 [OfficeFileTypes.isListed] 收录的类型
 * 统一进 Office 预览（避免音频、视频等落到代码编辑器），其余源码与普通文本仍走代码区。
 */
internal fun openWorkspaceFile(graph: AppGraph, path: String, fromBrowser: Boolean = false) {
    if (OfficeFileTypes.isListed(path)) {
        val office = OfficeFileTypes.isOffice(path)
        graph.shell.selectTab(if (office) WorkbenchTab.OFFICE else WorkbenchTab.DOCUMENTS)
        (if (office) graph.office else graph.documents).openPath(path, graph.workspace.currentProject())
    } else {
        if (!fromBrowser) graph.fileBrowser.follow(false)
        graph.shell.selectTab(WorkbenchTab.CODE)
        graph.workspace.openFile(path)
    }
}

@Composable
private fun CompactAction(label: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        label, color = palette.accent, fontSize = com.mio.theme.DeskType.detail, fontWeight = FontWeight.Medium,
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
