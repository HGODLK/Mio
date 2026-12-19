package com.deskone.ui.sidebar

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ThreadSearch
import com.deskone.motion.deskTween
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.PopupCard
import com.deskone.ui.components.DeskGlass
import com.deskone.ui.components.DialogBackdropBlur
import com.deskone.ui.chat.PopupOption
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.DeskModalDialog
import com.deskone.ui.settings.SettingsChoice
import com.deskone.ui.settings.SettingsField
import com.deskone.ui.settings.WorkspaceManagerDialog
import kotlin.math.roundToInt

/** 每个项目默认露出的会话数，多的收进"展开显示"。 */
private const val THREADS_PER_PROJECT = 5

/** 横屏常驻侧栏：收起时剩一条 64dp 的图标栏，展开和收起都是 200ms 的平滑过渡，不回弹。 */
@Composable
fun SidebarDocked(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val shellState by graph.shell.state.collectAsState()
    val open = shellState.sidebarOpen
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) { progress.animateTo(if (open) 1f else 0f, deskTween(200)) }
    val density = LocalDensity.current
    val showContent by remember { androidx.compose.runtime.derivedStateOf { progress.value > 0f } }
    val showRail by remember { androidx.compose.runtime.derivedStateOf { progress.value < 1f } }
    val railPx = with(density) { 64.dp.toPx() }
    val fullPx = with(density) { 288.dp.toPx() }
    Box(
        modifier = modifier
            .fillMaxHeight()
            .layout { measurable, constraints ->
                val p = progress.value.coerceIn(0f, 1f)
                val width = (railPx + (fullPx - railPx) * p).roundToInt().coerceIn(railPx.roundToInt(), constraints.maxWidth)
                val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                layout(width, placeable.height) { placeable.place(0, 0) }
            }
            .clipToBounds()
            .background(palette.lowest),
    ) {
        if (showContent) {
            SidebarContent(
                graph = graph,
                modifier = Modifier
                    .requiredWidth(288.dp)
                    .fillMaxHeight()
                    .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) },
                onCollapse = { graph.shell.setSidebar(false) },
                onNavigate = {},
                glassPriority = 1,
            )
        }
        if (showRail) {
            SidebarRail(
                graph = graph,
                enabled = !open,
                modifier = Modifier
                    .requiredWidth(64.dp)
                    .fillMaxHeight()
                    .align(Alignment.CenterStart)
                    .graphicsLayer { alpha = 1f - progress.value.coerceIn(0f, 1f) },
            )
        }
    }
}

/** 竖屏抽屉：从左边滑出，点空白处收起；打开会话或新建后自动收起。 */
@Composable
fun SidebarOverlay(graph: AppGraph, onDismiss: () -> Unit) {
    val shellState by graph.shell.state.collectAsState()
    val open = shellState.sidebarOpen
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) { progress.animateTo(if (open) 1f else 0f, deskTween(if (open) 220 else 180)) }
    if (!open && progress.value == 0f) return
    val drawerWidth = 304.dp
    val drawerPx = with(LocalDensity.current) { drawerWidth.toPx() }
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) * 0.32f }
                .background(Color.Black)
                .pointerInput(open) {
                    if (open) detectTapGestures { onDismiss() }
                },
        )
        SidebarContent(
            graph = graph,
            modifier = Modifier
                .width(drawerWidth)
                .fillMaxHeight()
                .graphicsLayer { translationX = -(1f - progress.value.coerceIn(0f, 1f)) * drawerPx },
            onCollapse = onDismiss,
            onNavigate = onDismiss,
            glassPriority = 20,
        )
    }
}

@Composable
private fun SidebarContent(
    graph: AppGraph,
    modifier: Modifier,
    onCollapse: (() -> Unit)?,
    onNavigate: () -> Unit,
    glassPriority: Int = 1,
) {
    val palette = LocalDeskPalette.current
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val selectedProjectId by graph.threads.selectedProjectId.collectAsState()
    val selectedThreadId by graph.threads.selectedThreadId.collectAsState()
    val pinnedIds by graph.threads.pinnedIds.collectAsState()
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val showAll = remember { mutableStateMapOf<String, Boolean>() }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var menuTarget by remember { mutableStateOf<ChatThread?>(null) }
    var menuAnchor by remember { mutableStateOf(Rect.Zero) }
    var renameTarget by remember { mutableStateOf<ChatThread?>(null) }
    var renameText by remember { mutableStateOf("") }
    var bindingId by remember { mutableStateOf<String?>(null) }
    var managerOpen by remember { mutableStateOf(false) }

    val live = threads.filter { !it.archived }
    val openThread: (ChatThread) -> Unit = {
        graph.threads.selectThread(it.id)
        onNavigate()
    }
    val openMenu: (ChatThread, Rect) -> Unit = { thread, bounds ->
        menuTarget = thread
        menuAnchor = bounds
    }

    DeskGlass(
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
        priority = glassPriority,
    ) {
        Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 8.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            if (onCollapse != null) {
                DeskIconButton(icon = Icons.Rounded.KeyboardArrowLeft, contentDescription = "收起侧栏", onClick = onCollapse)
            }
        }
        SidebarAction(Icons.Rounded.EditNote, "新聊天") {
            graph.threads.newThread()
            onNavigate()
        }
        if (searching) {
            SearchField(
                query = query,
                onQueryChange = { query = it },
                onClose = {
                    searching = false
                    query = ""
                },
            )
        } else {
            SidebarAction(Icons.Rounded.Search, "搜索") { searching = true }
        }
        val running by graph.agent.runningThreads.collectAsState()
        SidebarAction(Icons.Rounded.Dashboard, if (running.isEmpty()) "Agent 任务" else "Agent 任务 · ${running.size}") {
            graph.shell.setTasks(true)
        }
        SidebarAction(Icons.Rounded.FolderOpen, "工作区管理") { managerOpen = true }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (searching) {
                val needle = query.trim()
                val results = ThreadSearch.search(live, needle)
                if (needle.isNotEmpty() && results.isEmpty()) {
                    SectionHint("没有找到相关会话或消息")
                }
                results.forEach { hit ->
                    val thread = hit.thread
                    ThreadRow(
                        thread = thread,
                        selected = thread.id == selectedThreadId,
                        active = thread.id in running,
                        subtitle = hit.snippet?.let { "消息：$it" } ?: graph.threads.project(thread.projectId)?.name,
                        indent = false,
                        onOpen = {
                            graph.shell.locateMessage(thread.id, hit.messageId)
                            openThread(thread)
                        },
                        onMenu = { openMenu(thread, it) },
                    )
                }
            } else {
                val pinned = live.filter { it.id in pinnedIds }.sortedByDescending { it.updatedAt }
                if (pinned.isNotEmpty()) {
                    SectionHeading("置顶")
                    pinned.forEach { thread ->
                        ThreadRow(
                            thread = thread,
                            selected = thread.id == selectedThreadId,
                            active = thread.id in running,
                            subtitle = null,
                            indent = false,
                            onOpen = { openThread(thread) },
                            onMenu = { openMenu(thread, it) },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                SectionHeading("工作区")
                projects.forEach { project ->
                    val isCurrent = project.id == selectedProjectId
                    val isCollapsed = collapsed[project.id] ?: false
                    ProjectGroup(isCurrent) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (isCurrent) collapsed[project.id] = !isCollapsed else { collapsed[project.id] = false; graph.threads.selectProject(project.id) }
                                }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = project.name,
                                color = if (isCurrent) palette.textPrimary else palette.textSecondary,
                                fontSize = DeskType.body,
                                fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            DeskIconButton(Icons.Rounded.EditNote, "在" + project.name + "中新建对话", {
                                collapsed[project.id] = false
                                graph.threads.newInProject(project.id)
                                onNavigate()
                            }, size = 28.dp, iconSize = 16.dp)
                            Icon(
                                imageVector = if (isCollapsed) Icons.Rounded.KeyboardArrowRight else Icons.Rounded.KeyboardArrowDown,
                                contentDescription = if (isCollapsed) "展开项目" else "收起项目",
                                tint = palette.textMuted,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { collapsed[project.id] = !isCollapsed }
                                    .padding(6.dp),
                            )
                        }
                        if (!isCollapsed) {
                            val projectThreads = live.filter { it.projectId == project.id && it.id !in pinnedIds }.sortedByDescending { it.updatedAt }
                            if (projectThreads.isEmpty()) {
                                SectionHint("暂无对话")
                            }
                            val expandedAll = showAll[project.id] ?: false
                            val visible = if (expandedAll) projectThreads else projectThreads.take(THREADS_PER_PROJECT)
                            visible.forEach { thread ->
                                ThreadRow(
                                    thread = thread,
                                    selected = thread.id == selectedThreadId,
                                    active = thread.id in running,
                                    subtitle = null,
                                    indent = true,
                                    onOpen = { openThread(thread) },
                                    onMenu = { openMenu(thread, it) },
                                )
                            }
                            if (projectThreads.size > THREADS_PER_PROJECT) {
                                Text(
                                    text = if (expandedAll) "收起" else "展开显示（${projectThreads.size - THREADS_PER_PROJECT}）",
                                    color = palette.textMuted,
                                    fontSize = DeskType.detail,
                                    modifier = Modifier
                                        .padding(start = 24.dp, top = 2.dp, bottom = 2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showAll[project.id] = !expandedAll }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
        SidebarAction(Icons.Rounded.Settings, "设置") {
            graph.shell.openSettings(SettingsSection.GENERAL)
        }
        Spacer(Modifier.height(8.dp))
    }

    menuTarget?.let { target ->
        val pinnedNow = target.id in pinnedIds
        AnchoredPopup(
            expanded = true,
            onDismiss = { menuTarget = null },
            anchorBounds = menuAnchor,
            alignEnd = false,
            modifier = Modifier.width(200.dp),
        ) {
            PopupCard {
                PopupOption(if (pinnedNow) "取消置顶" else "置顶", null, false) {
                    graph.threads.togglePin(target.id)
                    menuTarget = null
                }
                PopupOption("重命名", null, false) {
                    renameTarget = target
                    renameText = target.title
                    menuTarget = null
                }
                PopupOption("绑定工作区", null, false) {
                    bindingId = target.id
                    menuTarget = null
                }
                PopupOption("归档", null, false) {
                    graph.agent.archiveThread(target.id)
                    menuTarget = null
                }
            }
        }
    }

    renameTarget?.let { target ->
        DeskModalDialog(onDismissRequest = { renameTarget = null }, modifier = Modifier.width(360.dp)) { close ->
            Text("重命名会话", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
            SettingsField(
                label = "标题",
                value = renameText,
                onValueChange = { renameText = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SettingsChoice("取消", false, close, Modifier.weight(1f))
                SettingsChoice("保存", true, {
                    graph.agent.renameThread(target.id, renameText)
                    close()
                }, Modifier.weight(1f))
            }
        }
    }
        }
    bindingId?.let { id ->
        com.deskone.ui.settings.WorkspaceBindingDialog(graph, id, { bindingId = null }) {
            collapsed[graph.threads.currentProject().id] = false
            onNavigate()
        }
    }
    if (managerOpen) WorkspaceManagerDialog(graph, onDismiss = { managerOpen = false })
}

@Composable
private fun SidebarAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
        Text(label, color = palette.textPrimary, fontSize = DeskType.body)
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, onClose: () -> Unit) {
    val palette = LocalDeskPalette.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.low)
            .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("搜索会话", color = palette.textMuted, fontSize = DeskType.body)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        DeskIconButton(icon = Icons.Rounded.Close, contentDescription = "关闭搜索", onClick = onClose, size = 30.dp, iconSize = 15.dp)
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        color = LocalDeskPalette.current.textMuted,
        fontSize = DeskType.caption,
        modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
    )
}

@Composable
private fun SectionHint(text: String) {
    Text(
        text,
        color = LocalDeskPalette.current.textMuted,
        fontSize = DeskType.detail,
        modifier = Modifier.padding(start = 34.dp, top = 4.dp, bottom = 6.dp),
    )
}

/** 一行会话：点开，长按出菜单（置顶、重命名、归档）。右边是多久前更新的。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadRow(
    active: Boolean,
    thread: ChatThread,
    selected: Boolean,
    subtitle: String?,
    indent: Boolean,
    onOpen: () -> Unit,
    onMenu: (Rect) -> Unit,
) {
    val palette = LocalDeskPalette.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 24.dp else 0.dp, top = 1.dp, bottom = 1.dp)
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.high else Color.Transparent)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(thread.id, onMenu) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            onMenu(bounds)
                        }
                    }
                }
            }
            .combinedClickable(onClick = onOpen, onLongClick = { onMenu(bounds) })
            .heightIn(min = 36.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = thread.title,
                color = if (selected) palette.textPrimary else palette.textSecondary,
                fontSize = DeskType.detail,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = listOfNotNull(subtitle, thread.backend.takeIf { it != AgentBackend.NONE }?.label).joinToString(" · ")
            if (secondary.isNotEmpty()) {
                Text(secondary, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        val phase = com.deskone.core.model.AgentTask.of(thread, active).phase
        if (active || phase == com.deskone.core.model.TaskPhase.FAILED) com.deskone.ui.PhaseLabel(phase)
        else Text(relativeTime(thread.updatedAt), color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1)
    }
}

@Composable
private fun SidebarRail(graph: AppGraph, enabled: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = modifier.background(palette.sidebar).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RailAction(Icons.Rounded.Menu, "展开侧栏", enabled) { graph.shell.setSidebar(true) }
        RailAction(Icons.Rounded.EditNote, "新聊天", enabled) { graph.threads.newThread() }
        RailAction(Icons.Rounded.Search, "搜索", enabled) { graph.shell.setCommands(true) }
        RailAction(Icons.Rounded.Dashboard, "Agent 任务 · Ctrl J", enabled) { graph.shell.setTasks(true) }
        RailAction(Icons.Rounded.PushPin, "置顶", enabled) { graph.shell.setSidebar(true) }
        Spacer(Modifier.weight(1f))
        RailAction(Icons.Rounded.Settings, "设置", enabled) { graph.shell.openSettings(SettingsSection.GENERAL) }
    }
}

@Composable
private fun RailAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val clickModifier = if (enabled) Modifier.clickable(onClick = onClick) else Modifier
    Box(
        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = LocalDeskPalette.current.textSecondary, modifier = Modifier.size(19.dp))
    }
}

/** 侧栏右侧的"多久前"，只到天，再久就写月日。 */
internal fun relativeTime(epochMillis: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = ((now - epochMillis).coerceAtLeast(0L)) / 60_000L
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes} 分钟"
        minutes < 60 * 24 -> "${minutes / 60} 小时"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} 天"
        else -> java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA).format(java.util.Date(epochMillis))
    }
}
