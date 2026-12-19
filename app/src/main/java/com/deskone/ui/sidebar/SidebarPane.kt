package com.deskone.ui.sidebar

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.motion.DeskPageHost
import com.deskone.motion.deskTween
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskGlassDefaults
import com.deskone.ui.components.DeskGlassPriority
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.GlassTone
import com.deskone.ui.components.WindowGlass
import kotlin.math.roundToInt

/** 横屏常驻侧栏：收起时剩一条 64dp 的图标栏，展开 280ms、收起 220ms 的平滑过渡，不回弹。 */
@Composable
fun SidebarDocked(graph: AppGraph, modifier: Modifier = Modifier) {
    val shellState by graph.shell.state.collectAsState()
    val open = shellState.sidebarOpen
    val uiState = remember { SidebarUiState() }
    val progress = remember { Animatable(if (open) 1f else 0f) }
    var wasOpen by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        progress.animateTo(if (open) 1f else 0f, deskTween(if (open) 280 else 220))
        if (!open && wasOpen) uiState.goHome()
        wasOpen = open
    }
    SidebarNavigationEffect(graph, uiState)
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
            .clipToBounds(),
    ) {
        if (showContent) {
            SidebarContent(
                graph = graph,
                uiState = uiState,
                modifier = Modifier
                    .requiredWidth(288.dp)
                    .fillMaxHeight()
                    .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) },
                onCollapse = { graph.shell.setSidebar(false) },
                onNavigate = {},
                glassPriority = DeskGlassPriority.Sidebar,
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

/**
 * 悬浮侧栏：内部导航页与设置动效一致（右进左出、返回左进右出），打开会话/新建后自动收起。
 * 边缘拖动跟随指针，松手后按临界阻尼归位。
 * 侧栏浮层不参与工作台的宽度布局，内部页面只在侧栏内切换，右侧对话/工作台保持不变。
 */
@Composable
fun SidebarOverlay(graph: AppGraph, progress: com.deskone.motion.DrawerMotion, onDismiss: () -> Unit) {
    val shellState by graph.shell.state.collectAsState()
    val open = shellState.sidebarOpen
    val uiState = remember { SidebarUiState() }
    val mounted by remember(progress) { androidx.compose.runtime.derivedStateOf { progress.value > 0f } }
    LaunchedEffect(mounted, open) { if (!open && !mounted) uiState.goHome() }
    SidebarNavigationEffect(graph, uiState)
    if (!open && !mounted) return
    val drawerWidth = 304.dp
    Box(Modifier.fillMaxSize()) {
        // 背景遮罩最大黑色 6%，随展开进度渐入；不做全屏模糊，避免占用同屏两层模糊预算。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.06f))
                .pointerInput(open) {
                    if (open) detectTapGestures { onDismiss() }
                },
        )
        SidebarContent(
            graph = graph,
            uiState = uiState,
            modifier = Modifier
                .padding(8.dp)
                .width(drawerWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    translationX = -(1f - p) * (size.width + 8.dp.toPx())
                    alpha = p
                    val scale = 0.985f + 0.015f * p
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                },
            onCollapse = onDismiss,
            onNavigate = onDismiss,
            glassPriority = DeskGlassPriority.Sidebar,
        )
    }
}

/** 外部入口（快捷键/命令面板）请求内部页：打开侧栏并切到指定页面，不再弹旧窗口。 */
@Composable
private fun SidebarNavigationEffect(graph: AppGraph, uiState: SidebarUiState) {
    val pending by SidebarNavigation.pending.collectAsState()
    LaunchedEffect(pending) {
        val request = pending ?: return@LaunchedEffect
        uiState.open(request)
        graph.shell.setSidebar(true)
        SidebarNavigation.consume(request)
    }
}

@Composable
private fun SidebarContent(
    graph: AppGraph,
    uiState: SidebarUiState,
    modifier: Modifier,
    onCollapse: (() -> Unit)?,
    onNavigate: () -> Unit,
    glassPriority: Int = DeskGlassPriority.Sidebar,
) {
    // 系统返回键先在侧栏内部返回上一级，再交给外壳收起侧栏。
    BackHandler(enabled = uiState.canGoBack) { uiState.back() }
    WindowGlass(
        modifier = modifier.fillMaxHeight(),
        // 悬浮侧栏四角一致 20dp；不透明度走侧栏档位（浅 0.66 / 深 0.62），内部不再铺不透明底色。
        shape = RoundedCornerShape(DeskGlassDefaults.SidebarCornerRadius),
        priority = glassPriority,
        tone = GlassTone.Sidebar,
    ) {
        Column(Modifier.fillMaxSize()) {
            DeskPageHost(
                target = uiState.page,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                plan = { from, to -> sidebarPageTransition(from, to) },
            ) { page ->
                when (page.kind) {
                    SidebarPageKind.HOME -> SidebarHomePage(graph, uiState, onCollapse, onNavigate)
                    SidebarPageKind.SEARCH -> SidebarSearchPage(graph, uiState, onCollapse, onNavigate)
                    SidebarPageKind.WORKSPACES -> SidebarWorkspacesPage(graph, uiState, onCollapse)
                    SidebarPageKind.DEVICE_PICKER -> SidebarDevicePickerPage(graph, uiState, onCollapse)
                    SidebarPageKind.TASKS -> SidebarTasksPage(
                        graph = graph,
                        uiState = uiState,
                        onCollapse = onCollapse,
                        onJump = { thread ->
                            graph.threads.selectThread(thread.id)
                            graph.shell.revealChat()
                            onNavigate()
                        },
                    )
                    SidebarPageKind.BIND -> SidebarBindPage(
                        graph = graph,
                        uiState = uiState,
                        threadId = page.arg.orEmpty(),
                        onCollapse = onCollapse,
                        onNavigate = onNavigate,
                    )
                }
            }
            SidebarAction(Icons.Rounded.Settings, "设置") {
                graph.shell.openSettings(SettingsSection.GENERAL)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun SidebarAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(DeskGlassDefaults.MenuRowCornerRadius))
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
private fun SidebarRail(graph: AppGraph, enabled: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = modifier.background(palette.base.copy(alpha = 0.66f)).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RailAction(Icons.Rounded.Menu, "展开侧栏", enabled) { graph.shell.setSidebar(true) }
        RailAction(Icons.Rounded.EditNote, "新聊天", enabled) { graph.threads.newThread() }
        RailAction(Icons.Rounded.Search, "搜索", enabled) {
            graph.shell.setSidebar(true)
            SidebarNavigation.openSearch()
        }
        val running = activeTaskThreads(graph)
        com.deskone.ui.components.SpringReveal(visible = running.isNotEmpty()) {
            RailAction(Icons.Rounded.Dashboard, "Agent 任务 · Ctrl J", enabled) {
                graph.shell.setSidebar(true)
                SidebarNavigation.openTasks()
            }
        }
        RailAction(Icons.Rounded.PushPin, "置顶", enabled) { graph.shell.setSidebar(true) }
        Spacer(Modifier.weight(1f))
        RailAction(Icons.Rounded.Settings, "设置", enabled) { graph.shell.openSettings(SettingsSection.GENERAL) }
    }
}

@Composable
private fun RailAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val clickModifier = if (enabled) Modifier.clickable(onClick = onClick) else Modifier
    Box(
        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(DeskGlassDefaults.MenuRowCornerRadius)).then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = LocalDeskPalette.current.textSecondary, modifier = Modifier.size(19.dp))
    }
}