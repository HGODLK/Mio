package com.deskone.ui.sidebar

import androidx.compose.animation.animateContentSize
import com.deskone.motion.retainedSwitch
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.motion.deskTween
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.state.WorkspacePresentation
import com.deskone.state.WorkspacePresentationState
import com.deskone.state.remainingThreadCount
import com.deskone.state.threadExpansionActionLabel
import com.deskone.state.visibleThreadCount
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.PopupOption
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.settings.bindThreadToWorkspace
import com.deskone.ui.settings.canRemoveWorkspace
import com.deskone.ui.settings.createUnnamedLocalWorkspace
import com.deskone.ui.settings.rememberWorkspaceSystemFolderPicker

/** 拖拽命中：返回窗口坐标 [point] 所在的工作区分组 ID。 */
internal fun findWorkspaceDropTarget(point: Offset, bounds: Map<String, Rect>): String? =
    bounds.entries.firstOrNull { it.value.contains(point) }?.key

/**
 * 侧栏主页：当前工作区标题 + 新建/搜索/更多，运行中 Agent 任务入口自动展开/收起，
 * 置顶会话、最近工作区、工作区卡片（长按/右键改名/移除/置顶）与拖拽会话到其他工作区。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SidebarHomePage(
    graph: AppGraph,
    uiState: SidebarUiState,
    onCollapse: (() -> Unit)?,
    onNavigate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val selectedProjectId by graph.threads.selectedProjectId.collectAsState()
    val selectedThreadId by graph.threads.selectedThreadId.collectAsState()
    val pinnedIds by graph.threads.pinnedIds.collectAsState()
    val running by graph.agent.runningThreads.collectAsState()
    val engine by graph.engine.status.collectAsState()
    val presentation = remember(context) { WorkspacePresentation.get(context) }
    val presentationStates by presentation.states.collectAsState()
    val workspaceMemory = remember(context) { WorkspaceSidebarMemoryStore.get(context) }
    val pinnedWorkspaces by workspaceMemory.pinnedIds.collectAsState()
    val recentWorkspaceIds by workspaceMemory.recentIds.collectAsState()

    LaunchedEffect(projects) {
        presentation.pruneMissing(projects.map { it.id })
        workspaceMemory.prune(projects.map { it.id })
    }
    LaunchedEffect(selectedProjectId) {
        if (selectedProjectId.isNotBlank()) workspaceMemory.rememberRecent(selectedProjectId)
    }

    val live = remember(threads) { sidebarLiveThreads(threads) }
    val manualOrder by workspaceMemory.manualOrder.collectAsState()
    val orderedProjects = remember(projects, pinnedWorkspaces, recentWorkspaceIds, manualOrder) {
        orderSidebarWorkspaces(projects, pinnedWorkspaces, manualOrder + recentWorkspaceIds)
    }
    val recentProjects = remember(projects, recentWorkspaceIds) {
        recentWorkspaceProjects(projects, recentWorkspaceIds)
    }
    val pickSystemFolder = rememberWorkspaceSystemFolderPicker(graph) { project ->
        presentation.setCollapsed(project.id, false)
    }

    var workspaceMoreOpen by remember { mutableStateOf(false) }
    var addAnchor by remember { mutableStateOf(Rect.Zero) }
    var workspaceMenuTarget by remember { mutableStateOf<Project?>(null) }
    val actions = remember { ThreadMenuState() }
    var renamingWorkspaceId by remember { mutableStateOf<String?>(null) }
    var workspaceRenameValue by remember { mutableStateOf("") }
    var renamingThreadId by remember { mutableStateOf<String?>(null) }
    var threadRenameValue by remember { mutableStateOf("") }
    var dragThreadId by remember { mutableStateOf<String?>(null) }
    var dragPoint by remember { mutableStateOf(Offset.Zero) }
    var flashKey by remember { mutableStateOf<String?>(null) }
    var flashNonce by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val workspaceBounds = remember { mutableStateMapOf<String, Rect>() }
    val dropTargetId = dragThreadId?.let { findWorkspaceDropTarget(dragPoint, workspaceBounds) }
    val scroll = uiState.scrollMemory.stateFor(SidebarPage.Home)
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val edge = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
    LaunchedEffect(dragThreadId, scroll, edge) {
        if (dragThreadId == null) return@LaunchedEffect
        while (true) {
            androidx.compose.runtime.withFrameNanos { }
            val y = dragPoint.y
            val distance = when {
                y < viewport.top + edge -> y - viewport.top - edge
                y > viewport.bottom - edge -> y - viewport.bottom + edge
                else -> 0f
            }
            if (distance != 0f) scroll.scrollBy(distance.coerceIn(-edge, edge) * .16f)
        }
    }

    // 创建/置顶迁移/拖拽落位后定位一次高亮脉冲，不重复播放。
    fun flash(key: String) {
        flashKey = key
        flashNonce += 1
    }

    fun openThread(thread: ChatThread) {
        graph.threads.selectThread(thread.id)
        onNavigate()
    }

    fun createUnnamedWorkspace() {
        if (!engine.ready) {
            graph.shell.showToast("运行环境就绪后即可创建本地工作区")
            return
        }
        createUnnamedLocalWorkspace(graph)
            .onSuccess { project ->
                graph.threads.selectProject(project.id)
                presentation.setCollapsed(project.id, false)
                renamingWorkspaceId = project.id
                workspaceRenameValue = project.name
                flash("project:${project.id}")
            }
            .onFailure { graph.shell.showToast(it.message ?: "无法创建工作区") }
    }

    fun saveThreadRename(thread: ChatThread) {
        val name = threadRenameValue.trim()
        if (name.isNotEmpty()) graph.agent.renameThread(thread.id, name)
        renamingThreadId = null
    }

    fun finishThreadDrag(threadId: String?) {
        val id = threadId ?: return
        val point = dragPoint
        dragThreadId = null
        val thread = threads.firstOrNull { it.id == id } ?: return
        val targetId = findWorkspaceDropTarget(point, workspaceBounds) ?: return
        if (targetId == thread.projectId) return
        val target = projects.firstOrNull { it.id == targetId } ?: return
        if (bindThreadToWorkspace(graph, thread, target)) {
            presentation.setCollapsed(targetId, false)
            flash(thread.id)
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SidebarAction(Icons.Rounded.EditNote, "新聊天") {
                    val created = graph.threads.newThread()
                    flash(created.id)
                    onNavigate()
                }
            }
            if (onCollapse != null) DeskIconButton(Icons.Rounded.KeyboardArrowLeft, "收起侧栏", onCollapse)
        }
        SidebarAction(Icons.Rounded.Search, "搜索") { uiState.open(SidebarPage.Search) }

        // Agent 任务入口：仅运行中展开，全部结束自动收起。
        SidebarRunningTasksEntry(
            graph = graph,
            onOpenTasks = { uiState.open(SidebarPage.Tasks) },
            onOpenThread = { thread -> openThread(thread) },
        )
        if (dragThreadId != null) {
            val targetName = projects.firstOrNull { it.id == dropTargetId }?.name
            Text(
                if (targetName != null) "松开以移动到「$targetName」" else "拖到工作区分组以移动会话",
                color = palette.accent,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
            )
        }

        val membership = remember(live) { live.map { it.id }.toSet() }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .retainedSwitch(membership, opaque = false)
                .onGloballyPositioned { viewport = it.boundsInWindow() }
                .verticalScroll(scroll),
        ) {
          SidebarSelectionSurface(
              selectedKey = selectedThreadId,
              flashKey = flashKey?.takeUnless { it == selectedThreadId },
              scroll = uiState.scrollMemory.stateFor(SidebarPage.Home),
              flashNonce = flashNonce,
              modifier = Modifier.fillMaxWidth(),
          ) {
           Column(Modifier.fillMaxWidth().animateContentSize(deskTween(240)).padding(horizontal = 8.dp, vertical = 4.dp)) {
            val pinned = live.filter { it.id in pinnedIds }.sortedByDescending { it.updatedAt }
            if (pinned.isNotEmpty()) {
                SidebarSectionHeading("置顶")
                pinned.forEach { thread ->
                    key(thread.id) {
                        HomeThreadEntry(
                            graph = graph,
                            thread = thread,
                            selected = thread.id == selectedThreadId,
                            active = thread.id in running,
                            subtitle = null,
                            indent = false,
                            pinned = true,
                            renaming = renamingThreadId == thread.id,
                            renameValue = threadRenameValue,
                            onRenameValue = { threadRenameValue = it.take(120) },
                            onRenameSave = { saveThreadRename(thread) },
                            onRenameSkip = { renamingThreadId = null },
                            onOpen = { openThread(thread) },
                            onMenu = { target, rect ->
                                workspaceMenuTarget = null; actions.open(target, rect)
                            },
                            onDragStart = { target, point ->
                                dragThreadId = target.id
                                dragPoint = point
                            },
                            onDrag = { point -> dragPoint = point },
                            onDragEnd = { finishThreadDrag(thread.id) },
                            dragging = dragThreadId == thread.id,
                            onTogglePin = {
                                graph.threads.togglePin(thread.id)
                                flash(thread.id)
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (projects.size > 1 && recentProjects.isNotEmpty()) {
                SidebarSectionHeading("最近工作区")
                recentProjects.forEach { project ->
                    key("recent-${project.id}") {
                        val current = project.id == selectedProjectId
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = null,
                                ) { graph.threads.selectProject(project.id) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = if (current) palette.accent else palette.textMuted,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                project.name,
                                color = if (current) palette.textPrimary else palette.textSecondary,
                                fontSize = DeskType.detail,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (current) {
                                Text("当前", color = palette.accent, fontSize = DeskType.micro, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // “工作区”标题 + ＋ 与更多替代旧顶部管理入口。
            Row(
                Modifier.fillMaxWidth().heightIn(min = 30.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "工作区",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                )
                DeskIconButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "新建工作区",
                    modifier = Modifier.onGloballyPositioned { addAnchor = it.boundsInWindow() },
                    onClick = { workspaceMoreOpen = !workspaceMoreOpen },
                    size = 26.dp,
                    iconSize = 15.dp,
                )
                DeskIconButton(Icons.Rounded.MoreHoriz, "工作区管理", {
                    workspaceMoreOpen = false
                    uiState.open(SidebarPage.Workspaces)
                }, size = 28.dp, iconSize = 16.dp)
            }
            com.deskone.ui.components.AnchoredPopup(
                workspaceMoreOpen, { workspaceMoreOpen = false }, anchorBounds = addAnchor,
                alignEnd = true, modifier = Modifier.width(226.dp),
            ) {
                com.deskone.ui.chat.PopupCard {
                    SidebarAction(Icons.Rounded.Add, "新建空白工作区") {
                        workspaceMoreOpen = false
                        createUnnamedWorkspace()
                    }
                    SidebarAction(Icons.Rounded.FolderOpen, "打开设备文件夹") {
                        workspaceMoreOpen = false
                        uiState.open(SidebarPage.DevicePicker)
                    }
                    SidebarAction(Icons.Rounded.Folder, "通过系统选择文件夹") {
                        workspaceMoreOpen = false
                        pickSystemFolder()
                    }
                }
            }

            orderedProjects.forEach { project ->
                key(project.id) {
                    val isCurrent = project.id == selectedProjectId
                    val state = presentationStates[project.id] ?: presentation.stateOf(project.id)
                    val isCollapsed = state.collapsed
                    val isPinnedWorkspace = project.id in pinnedWorkspaces
                    ProjectGroup(
                        selected = isCurrent,
                        dropTarget = dragThreadId != null && dropTargetId == project.id,
                        motionKey = "project:${project.id}",
                        modifier = Modifier.onGloballyPositioned { workspaceBounds[project.id] = it.boundsInWindow() },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .pointerInput(project.id) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                                event.changes.forEach { it.consume() }
                                                actions.dismiss(); workspaceMenuTarget = project
                                            }
                                        }
                                    }
                                }
                                .combinedClickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
                                    onClick = {
                                        // 点击当前工作区切换收起/展开；切换其它工作区保留它自己的折叠记忆，不强制展开。
                                        if (isCurrent) presentation.toggleCollapsed(project.id) else graph.threads.selectProject(project.id)
                                    },
                                    onLongClick = {
                                        actions.dismiss(); workspaceMenuTarget = project
                                    },
                                )
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = if (isCurrent) palette.accent else palette.textMuted, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = project.name,
                                color = if (isCurrent) palette.textPrimary else palette.textSecondary,
                                fontSize = DeskType.body,
                                fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isPinnedWorkspace) {
                                Icon(
                                    Icons.Rounded.PushPin,
                                    contentDescription = "已置顶工作区",
                                    tint = palette.accent,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            if (isCollapsed) Text(live.count { it.projectId == project.id }.toString(), color = if (isCurrent) palette.accent else palette.textMuted, fontSize = DeskType.caption)
                            DeskIconButton(
                                Icons.Rounded.EditNote,
                                "在${project.name}中新建对话",
                                {
                                    presentation.setCollapsed(project.id, false)
                                    val created = graph.threads.newInProject(project.id)
                                    flash(created.id)
                                    onNavigate()
                                },
                                size = 28.dp,
                                iconSize = 16.dp,
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowRight,
                                contentDescription = if (isCollapsed) "展开项目" else "收起项目",
                                tint = palette.textMuted,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { presentation.toggleCollapsed(project.id) }
                                    .projectChevron(isCollapsed)
                                    .padding(6.dp),
                            )
                        }
                        if (renamingWorkspaceId == project.id) {
                            SidebarInlineRename(
                                value = workspaceRenameValue,
                                onValueChange = { workspaceRenameValue = it.take(60) },
                                onSave = {
                                    if (workspaceRenameValue.isNotBlank()) {
                                        graph.workspaceManager.rename(project.id, workspaceRenameValue.trim())
                                    }
                                    renamingWorkspaceId = null
                                },
                                onSkip = { renamingWorkspaceId = null },
                                label = "工作区名称",
                            )
                        }
                        ProjectThreads(expanded = !isCollapsed) {
                            val projectThreads = live.filter { it.projectId == project.id && it.id !in pinnedIds }
                                .sortedByDescending { it.updatedAt }
                            if (projectThreads.isEmpty()) {
                                SidebarSectionHint("暂无对话")
                            }
                            val visibleCount = visibleThreadCount(projectThreads.size, state.expandedBatches)
                            val remainingCount = remainingThreadCount(projectThreads.size, state.expandedBatches)
                            projectThreads.take(visibleCount).forEach { thread ->
                                key(thread.id) {
                                    HomeThreadEntry(
                                        graph = graph,
                                        thread = thread,
                                        selected = thread.id == selectedThreadId,
                                        active = thread.id in running,
                                        subtitle = null,
                                        indent = true,
                                        pinned = false,
                                        renaming = renamingThreadId == thread.id,
                                        renameValue = threadRenameValue,
                                        onRenameValue = { threadRenameValue = it.take(120) },
                                        onRenameSave = { saveThreadRename(thread) },
                                        onRenameSkip = { renamingThreadId = null },
                                        onOpen = { openThread(thread) },
                                        onMenu = { target, rect ->
                                            workspaceMenuTarget = null; actions.open(target, rect)
                                        },
                                        onDragStart = { target, point ->
                                            dragThreadId = target.id
                                            dragPoint = point
                                        },
                                        onDrag = { point -> dragPoint = point },
                                        onDragEnd = { finishThreadDrag(thread.id) },
                                        dragging = dragThreadId == thread.id,
                                        onTogglePin = {
                                            graph.threads.togglePin(thread.id)
                                            flash(thread.id)
                                        },
                                    )
                                }
                            }
                            val expansionLabel = threadExpansionActionLabel(projectThreads.size, state.expandedBatches)
                            if (expansionLabel != null) {
                                Text(
                                    text = expansionLabel,
                                    color = palette.textMuted,
                                    fontSize = DeskType.detail,
                                    modifier = Modifier
                                        .padding(start = 24.dp, top = 2.dp, bottom = 2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            if (remainingCount > 0) presentation.expandMore(project.id)
                                            else presentation.collapseExpanded(project.id)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
           }
          }
        }

        workspaceMenuTarget?.let { target ->
            val pinnedNow = target.id in pinnedWorkspaces
            val removable = canRemoveWorkspace(target, threads)
            SidebarActions(target.name, { workspaceMenuTarget = null }) {
                    val group = orderedProjects.filter { (it.id in pinnedWorkspaces) == pinnedNow }.map { it.id }
                    val position = group.indexOf(target.id)
                    PopupOption("上移", null, false, enabled = position > 0) {
                        workspaceMemory.move(group, position, -1, pinnedNow)
                        workspaceMenuTarget = null
                    }
                    PopupOption("下移", null, false, enabled = position in 0 until group.lastIndex) {
                        workspaceMemory.move(group, position, 1, pinnedNow)
                        workspaceMenuTarget = null
                    }
                    PopupOption(if (pinnedNow) "取消置顶" else "置顶", null, false) {
                        workspaceMemory.togglePinned(target.id)
                        workspaceMenuTarget = null
                    }
                    PopupOption("重命名", null, false) {
                        presentation.setCollapsed(target.id, false)
                        renamingWorkspaceId = target.id
                        workspaceRenameValue = target.name
                        workspaceMenuTarget = null
                    }
                    PopupOption("移除记录", subtitle = if (removable) null else "需先归档或移走全部对话", selected = false, enabled = removable) {
                        graph.workspaceManager.remove(target.id)
                        graph.shell.showToast("已移除工作区记录，原文件保留")
                        workspaceMenuTarget = null
                    }
                    PopupOption("管理工作区", null, false) {
                        workspaceMenuTarget = null
                        uiState.open(SidebarPage.Workspaces)
                    }
            }
        }

        // 会话长按/右键菜单。
        ThreadActionsMenu(graph, actions, pinnedIds,
            rename = { target ->
                renamingThreadId = target.id
                threadRenameValue = target.title
            },
            bind = { uiState.open(SidebarPage.bind(it.id)) },
            pinned = { flash(it.id) },
        )
    }
}

@Composable
private fun HomeThreadEntry(
    graph: AppGraph,
    thread: ChatThread,
    selected: Boolean,
    active: Boolean,
    subtitle: String?,
    indent: Boolean,
    pinned: Boolean,
    renaming: Boolean,
    renameValue: String,
    onRenameValue: (String) -> Unit,
    onRenameSave: () -> Unit,
    onRenameSkip: () -> Unit,
    onOpen: () -> Unit,
    onMenu: (ChatThread, Rect) -> Unit,
    onDragStart: (ChatThread, Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    dragging: Boolean,
    onTogglePin: () -> Unit,
) {
    SidebarThreadSlot(
        graph = graph,
        thread = thread,
        selected = selected,
        active = active,
        subtitle = subtitle,
        indent = indent,
        pinned = pinned,
        renaming = renaming,
        renameValue = renameValue,
        onRenameValue = onRenameValue,
        onRenameSave = onRenameSave,
        onRenameSkip = onRenameSkip,
        onOpen = onOpen,
        onMenu = { rect -> onMenu(thread, rect) },
        onQuickPin = onTogglePin,
        dragging = dragging,
        onDragStart = { point -> onDragStart(thread, point) },
        onDrag = onDrag,
        onDragEnd = onDragEnd,
    )
}