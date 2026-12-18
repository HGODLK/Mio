package com.deskone.ui.sidebar

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.motion.deskSpring
import com.deskone.ui.settings.SettingsChoice
import com.deskone.ui.settings.SettingsField
import com.deskone.core.model.AgentBackend
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskRadius
import com.deskone.theme.LocalDeskPalette
import kotlin.math.roundToInt
import com.deskone.theme.DeskType

@Composable
fun SidebarDocked(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val shellState by graph.shell.state.collectAsState()
    val open = shellState.sidebarOpen
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) {
        val velocity = progress.velocity
        progress.animateTo(if (open) 1f else 0f, deskSpring(260f), initialVelocity = velocity)
    }
    val density = LocalDensity.current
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
            .background(palette.sidebar),
    ) {
        SidebarContent(
            graph = graph,
            modifier = Modifier
                .requiredWidth(288.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationX = -(1f - p) * (fullPx - railPx)
                },
            onCollapse = { graph.shell.setSidebar(false) },
        )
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

@Composable
fun SidebarOverlay(graph: AppGraph, onDismiss: () -> Unit) {
    val shellState by graph.shell.state.collectAsState()
    val open = shellState.sidebarOpen
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) {
        val velocity = progress.velocity
        progress.animateTo(if (open) 1f else 0f, deskSpring(280f), initialVelocity = velocity)
    }
    val drawerWidth = 304.dp
    val drawerPx = with(LocalDensity.current) { drawerWidth.toPx() }
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) * 0.52f }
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
        )
    }
}

@Composable
private fun SidebarContent(
    graph: AppGraph,
    modifier: Modifier,
    onCollapse: (() -> Unit)?,
) {
    val palette = LocalDeskPalette.current
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val selectedProjectId by graph.threads.selectedProjectId.collectAsState()
    val selectedThreadId by graph.threads.selectedThreadId.collectAsState()
    val backend by graph.settings.agentBackend.collectAsState()
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var renameTarget by remember { mutableStateOf<ChatThread?>(null) }
    var renameText by remember { mutableStateOf("") }

    Column(modifier.background(palette.sidebar)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(54.dp).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("DeskOne", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
            }
            if (onCollapse != null) {
                com.deskone.ui.components.DeskIconButton(
                    icon = Icons.Rounded.KeyboardArrowLeft,
                    contentDescription = "折叠侧栏",
                    onClick = onCollapse,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { graph.threads.newThread() }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
            Text("新聊天", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.Medium)
        }
        com.deskone.ui.components.DeskDivider(Modifier.padding(horizontal = 10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp)) {
            Text(
                text = "项目",
                color = palette.textMuted,
                fontSize = DeskType.caption,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
            )
            projects.forEach { project ->
                val isCurrent = project.id == selectedProjectId
                val isExpanded = expanded[project.id] ?: true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { graph.threads.selectProject(project.id) }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                expanded[project.id] = !isExpanded
                                if (!isCurrent) graph.threads.selectProject(project.id)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                            contentDescription = "折叠项目",
                            tint = palette.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = if (isCurrent) palette.accent else palette.textMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = project.name,
                        color = if (isCurrent) palette.textPrimary else palette.textSecondary,
                        fontSize = DeskType.body,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (isExpanded) {
                    val projectThreads = threads.filter { it.projectId == project.id && !it.archived }.sortedByDescending { it.updatedAt }
                    if (projectThreads.isEmpty()) {
                        Text("暂无对话", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 34.dp, top = 5.dp, bottom = 8.dp))
                    }
                    projectThreads.forEach { thread ->
                        val selected = thread.id == selectedThreadId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 22.dp, top = 1.dp, bottom = 1.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) palette.high else Color.Transparent)
                                .clickable { graph.threads.selectThread(thread.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selected) {
                                Box(Modifier.size(5.dp).background(palette.accent, RoundedCornerShape(99.dp)))
                                Spacer(Modifier.width(7.dp))
                            }
                             if (thread.backend != com.deskone.core.model.AgentBackend.DSH) {
                                 Text(
                                     text = backendBadge(thread.backend),
                                     color = palette.textMuted,
                                     fontSize = DeskType.caption,
                                     fontWeight = FontWeight.SemiBold,
                                     modifier = Modifier
                                         .padding(end = 6.dp)
                                         .clip(RoundedCornerShape(DeskRadius.control))
                                         .background(palette.low)
                                         .padding(horizontal = 5.dp, vertical = 2.dp),
                                 )
                             }
                            Text(
                                text = thread.title,
                                color = if (selected) palette.textPrimary else palette.textSecondary,
                                fontSize = DeskType.detail,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Text(
                                    "改名",
                                    color = palette.textMuted,
                                    fontSize = DeskType.caption,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                        renameTarget = thread
                                        renameText = thread.title
                                    }.padding(horizontal = 5.dp, vertical = 3.dp),
                                )
                                Text(
                                    "归档",
                                    color = palette.textMuted,
                                    fontSize = DeskType.caption,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                        if (thread.backend == com.deskone.core.model.AgentBackend.DSH) graph.chat.archiveThread(thread.id) else graph.agent.archiveThread(thread.id)
                                    }.padding(horizontal = 5.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        com.deskone.ui.components.DeskDivider(Modifier.padding(horizontal = 10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { graph.shell.openSettings(SettingsSection.MODEL) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.Settings, contentDescription = "设置", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text("设置", color = palette.textSecondary, fontSize = DeskType.body, fontWeight = FontWeight.Medium)
                Text(
                    backend.label,
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    renameTarget?.let { target ->
        Dialog(onDismissRequest = { renameTarget = null }) {
            Surface(shape = RoundedCornerShape(20.dp), color = palette.container, border = null, shadowElevation = 24.dp) {
                Column(Modifier.width(360.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("重命名会话", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                    SettingsField(
                        label = "标题",
                        value = renameText,
                        onValueChange = { renameText = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SettingsChoice("取消", false, { renameTarget = null }, Modifier.weight(1f))
                        SettingsChoice("保存", true, {
                            if (target.backend == com.deskone.core.model.AgentBackend.DSH) graph.chat.renameThread(target.id, renameText) else graph.agent.renameThread(target.id, renameText)
                            renameTarget = null
                        }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarRail(graph: AppGraph, enabled: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = modifier.background(palette.sidebar).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RailAction(Icons.Rounded.Menu, "展开侧栏", enabled) { graph.shell.setSidebar(true) }
        RailAction(Icons.Rounded.Add, "新聊天", enabled) {
            graph.threads.newThread()
            graph.shell.setSidebar(true)
        }
        RailAction(Icons.Rounded.Folder, "右侧工作台", enabled) { graph.shell.toggleWorkbench() }
        Spacer(Modifier.weight(1f))
        RailAction(Icons.Rounded.Settings, "设置", enabled) { graph.shell.openSettings(SettingsSection.MODEL) }
        Box(
            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(palette.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Text("D", color = palette.accent, fontWeight = FontWeight.Bold, fontSize = DeskType.body)
        }
    }
}

@Composable
private fun RailAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val clickModifier = if (enabled) Modifier.clickable(onClick = onClick) else Modifier
    Box(
        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = LocalDeskPalette.current.textSecondary, modifier = Modifier.size(19.dp))
    }
}

/** 外部 Agent 会话在侧栏里的小标记，用文字代替图标。 */
private fun backendBadge(backend: AgentBackend): String = when (backend) {
    AgentBackend.CLAUDE_CODE -> "CC"
    AgentBackend.CODEX -> "CX"
    AgentBackend.ANTIGRAVITY -> "ACP"
    AgentBackend.DSH -> "DSH"
}