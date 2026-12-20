package com.mio.ui.sidebar

import com.mio.motion.retainedSwitch
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.motion.deskTween
import com.mio.core.model.ChatThread
import com.mio.state.WorkspacePresentation
import com.mio.state.remainingThreadCount
import com.mio.state.threadExpansionActionLabel
import com.mio.state.visibleThreadCount
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton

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
    val orderedProjects = remember(projects, pinnedWorkspaces, manualOrder) {
        orderSidebarWorkspaces(projects, pinnedWorkspaces, manualOrder)
    }
    val recentProjects = remember(projects, recentWorkspaceIds) {
        recentWorkspaceProjects(projects, recentWorkspaceIds)
    }
    val actions = remember { ThreadMenuState() }
    var renamingThreadId by remember { mutableStateOf<String?>(null) }
    var threadRenameValue by remember { mutableStateOf("") }
    var dragThreadId by remember { mutableStateOf<String?>(null) }
    var dragPoint by remember { mutableStateOf(Offset.Zero) }
    var flashKey by remember { mutableStateOf<String?>(null) }
    var flashNonce by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    val order = remember(context) { ThreadOrder(context) }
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


    fun saveThreadRename(thread: ChatThread) {
        val name = threadRenameValue.trim()
        if (name.isNotEmpty()) graph.agent.renameThread(thread.id, name)
        renamingThreadId = null
    }

    val source = live.firstOrNull { it.id == dragThreadId }
    val origin = dragThreadId?.let { bounds[it] }
    val destination = if (source == null || origin == null) null else live
        .filter { canReorder(source, it, pinnedIds) }
        .filter {
            val y = bounds[it.id]?.center?.y ?: return@filter false
            if (dragPoint.y > origin.center.y) y > origin.center.y && y <= dragPoint.y
            else y < origin.center.y && y >= dragPoint.y
        }.minByOrNull { kotlin.math.abs(bounds.getValue(it.id).center.y - dragPoint.y) }

    fun displacement(thread: ChatThread): Float {
        if (origin == null || source == null || destination == null || !canReorder(source, thread, pinnedIds)) return 0f
        val y = bounds[thread.id]?.center?.y ?: return 0f
        val end = bounds[destination.id]?.center?.y ?: return 0f
        return when {
            y > origin.center.y && y <= end -> -origin.height
            y < origin.center.y && y >= end -> origin.height
            else -> 0f
        }
    }

    fun finishThreadDrag(threadId: String?) {
        if (source != null && source.id == threadId && destination != null)
            order.move(source, destination, live, pinnedIds)
        dragThreadId = null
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

        val membership = remember(live) { live.map { it.id }.toSet() }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .retainedSwitch(membership, opaque = false)
                .onGloballyPositioned { viewport = it.boundsInWindow() }
                .verticalScroll(scroll),
        ) {
          SidebarSelectionSurface(
              flashKey = flashKey?.takeUnless { it == selectedThreadId },
              scroll = uiState.scrollMemory.stateFor(SidebarPage.Home),
              flashNonce = flashNonce,
              modifier = Modifier.fillMaxWidth(),
          ) {
           Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            val pinned = order.arrange(live.filter { it.id in pinnedIds })
            if (pinned.isNotEmpty()) {
                SidebarSectionHeading("置顶")
                pinned.forEach { thread ->
                    key(thread.id) {
                        HomeThreadEntry(
                            bounds = bounds, offset = displacement(thread), sorting = source != null,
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
                                actions.open(target, rect)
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

            SidebarWorkspaceHeading(graph)
            orderedProjects.forEach { project ->
                key(project.id) {
                    val isCurrent = project.id == selectedProjectId
                    val state = presentationStates[project.id] ?: presentation.stateOf(project.id)
                    val isCollapsed = state.collapsed
                    val isPinnedWorkspace = project.id in pinnedWorkspaces
                    ProjectGroup(
                        selected = isCurrent,
                        dropTarget = false,
                        motionKey = "project:${project.id}",
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
                                    onClick = {
                                        // 点击当前工作区切换收起/展开；切换其它工作区保留它自己的折叠记忆，不强制展开。
                                        if (isCurrent) presentation.toggleCollapsed(project.id) else graph.threads.selectProject(project.id)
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
                        ProjectThreads(expanded = !isCollapsed) {
                            val projectThreads = order.arrange(live.filter { it.projectId == project.id && it.id !in pinnedIds })
                            if (projectThreads.isEmpty()) {
                                SidebarSectionHint("暂无对话")
                            }
                            val visibleCount = visibleThreadCount(projectThreads.size, state.expandedBatches)
                            val remainingCount = remainingThreadCount(projectThreads.size, state.expandedBatches)
                            projectThreads.take(visibleCount).forEach { thread ->
                                key(thread.id) {
                                    HomeThreadEntry(
                            bounds = bounds, offset = displacement(thread), sorting = source != null,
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
                                            actions.open(target, rect)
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


        // 会话长按/右键菜单。
        ThreadActionsMenu(graph, actions, pinnedIds,
            rename = { target ->
                renamingThreadId = target.id
                threadRenameValue = target.title
            },
            pinned = { flash(it.id) },
        )
    }
}

@Composable
private fun HomeThreadEntry(
    bounds: MutableMap<String, Rect>, offset: Float, sorting: Boolean,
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
    androidx.compose.runtime.DisposableEffect(thread.id) { onDispose { bounds.remove(thread.id) } }
    val shift = androidx.compose.animation.core.animateFloatAsState(offset,
        if (sorting) com.mio.motion.deskTween(165) else androidx.compose.animation.core.snap(), label = "会话避让")
    Box(Modifier.fillMaxWidth().zIndex(if (dragging) 2f else 0f)
        .onGloballyPositioned { bounds[thread.id] = it.boundsInWindow() }
        .graphicsLayer { translationY = if (sorting) shift.value else 0f }) {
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
}
