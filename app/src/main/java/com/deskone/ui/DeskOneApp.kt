package com.deskone.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deskone.AppContainer
import com.deskone.AppGraph
import com.deskone.core.model.DeskLayoutMode
import com.deskone.motion.deskSpring
import com.deskone.theme.DeskOneTheme
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.ChatPane
import com.deskone.ui.components.DeskCard
import com.deskone.ui.settings.SettingsDialog
import com.deskone.ui.sidebar.SidebarDocked
import com.deskone.ui.sidebar.SidebarOverlay
import com.deskone.ui.workbench.WorkbenchPane
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import com.deskone.theme.DeskType

@Composable
fun DeskOneApp(container: AppContainer) {
    val boot by container.bootstrap.collectAsStateWithLifecycle()
    val graph = container.graph
    if (boot.ready && graph != null) {
        val themeSetting by graph.settings.themeLight.collectAsStateWithLifecycle()
        val systemDark = isSystemInDarkTheme()
        val light = themeSetting ?: !systemDark
        DeskOneTheme(forceLight = themeSetting) {
            DeskOneReady(graph = graph, lightTheme = light)
        }
    } else {
        DeskOneTheme(forceLight = false) {
            LoadingScreen(error = boot.error, onRetry = container::retry)
        }
    }
}

@Composable
private fun LoadingScreen(error: String?, onRetry: () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(Modifier.fillMaxSize().background(palette.lowest), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            if (error == null) {
                CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                Text("正在初始化 DeskOne 工作台…", color = palette.textSecondary, fontSize = DeskType.body)
            } else {
                Text("DeskOne 初始化失败", color = palette.danger, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                Text(error, color = palette.textSecondary, fontSize = DeskType.detail, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
                Text(
                    "重试",
                    color = palette.onAccent,
                    fontSize = DeskType.detail,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.accent).clickable(onClick = onRetry).padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun DeskOneReady(graph: AppGraph, lightTheme: Boolean) {
    val palette = LocalDeskPalette.current
    val view = LocalView.current
    val shell by graph.shell.state.collectAsStateWithLifecycle()
    val density = LocalDensity.current

    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null && !view.isInEditMode) {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightTheme
                isAppearanceLightNavigationBars = lightTheme
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(palette.lowest)) {
        val mode = DeskLayoutMode.from(maxWidth, maxHeight)
        LaunchedEffect(mode.ratio) { graph.shell.onLayoutMode(mode) }

        val overlayOpen = mode.sidebarOverlay && shell.sidebarOpen
        val phoneWorkbench = !mode.workbenchDocked && shell.workbenchOpen
        BackHandler(enabled = shell.settingsOpen || overlayOpen || phoneWorkbench) {
            when {
                shell.settingsOpen -> graph.shell.closeSettings()
                overlayOpen -> graph.shell.setSidebar(false)
                phoneWorkbench -> graph.shell.setWorkbench(false)
            }
        }

        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxSize()) {
                if (!mode.sidebarOverlay) {
                    SidebarDocked(graph, Modifier.fillMaxHeight())
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (mode.workbenchDocked) {
                        DockedContent(graph, mode, workbenchVisible = shell.workbenchOpen)
                    } else {
                        PhoneContent(graph, mode, workbenchOpen = shell.workbenchOpen)
                    }
                    if (mode.sidebarOverlay) {
                        SidebarOverlay(graph, onDismiss = { graph.shell.setSidebar(false) })
                    }
                }
            }
            shell.toast?.let { toast ->
                Box(Modifier.fillMaxSize().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.highest,
                        border = androidx.compose.foundation.BorderStroke(1.dp, palette.strong),
                        shadowElevation = 14.dp,
                    ) {
                        Text(toast.text, color = palette.textPrimary, fontSize = DeskType.detail, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                    }
                }
            }
        }
        if (shell.settingsOpen) {
            SettingsDialog(graph = graph, onDismiss = { graph.shell.closeSettings() })
        }
    }
}

@Composable
private fun DockedContent(graph: AppGraph, mode: DeskLayoutMode, workbenchVisible: Boolean) {
    val shellState by graph.shell.state.collectAsState()
    val initialSplit = shellState.splitRatio
    val split = remember { Animatable(initialSplit) }
    var liveSplit by remember { mutableFloatStateOf(initialSplit) }
    val palette = LocalDeskPalette.current
    val density = LocalDensity.current
    val splitterPx = with(density) { 8.dp.toPx() }
    var containerWidthPx by remember { mutableIntStateOf(0) }
    val availableWidth = (containerWidthPx - splitterPx).coerceAtLeast(1f)

    Layout(
        content = {
            ChatPane(graph, mode, Modifier.fillMaxSize())
            // 右侧工作台按需组合：关闭时不创建、不测量，避免内嵌 WebView 被 0 尺寸约束错误布局。
            if (workbenchVisible) {
                SplitHandle(
                    split = split,
                    currentRatio = { liveSplit },
                    onRatioChange = { liveSplit = it },
                    availableWidth = availableWidth,
                    enabled = true,
                    onSettled = graph.shell::setSplitRatio,
                    modifier = Modifier.fillMaxHeight().width(8.dp).background(palette.lowest),
                )
                WorkbenchPane(
                    graph = graph,
                    modifier = Modifier.fillMaxSize(),
                    terminalPersistent = mode.terminalPersistent,
                )
            }
        },
        modifier = Modifier.fillMaxSize().onSizeChanged { containerWidthPx = it.width },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        if (!workbenchVisible) {
            val left = measurables[0].measure(Constraints.fixed(w, h))
            layout(w, h) { left.placeRelative(0, 0) }
        } else {
            val splitterWidth = splitterPx.roundToInt()
            val available = (w - splitterWidth).coerceAtLeast(0)
            val fraction = liveSplit.coerceIn(0.32f, 0.62f)
            val leftWidth = (available * fraction).roundToInt().coerceIn(0, available)
            val rightWidth = (available - leftWidth).coerceAtLeast(0)
            val left = measurables[0].measure(Constraints.fixed(leftWidth.coerceAtLeast(0), h))
            val splitter = measurables[1].measure(Constraints.fixed(splitterWidth, h))
            val right = measurables[2].measure(Constraints.fixed(rightWidth, h))
            layout(w, h) {
                left.placeRelative(0, 0)
                splitter.placeRelative(leftWidth, 0)
                right.placeRelative(leftWidth + splitterWidth, 0)
            }
        }
    }
}

@Composable
private fun SplitHandle(
    split: Animatable<Float, AnimationVector1D>,
    currentRatio: () -> Float,
    onRatioChange: (Float) -> Unit,
    availableWidth: Float,
    enabled: Boolean,
    onSettled: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    var dragging by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .then(
                if (enabled) Modifier.pointerInput(availableWidth, enabled) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        settleJob?.cancel()
                        settleJob = null
                        dragging = true
                        down.consume()
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var pointerId = down.id
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (!change.pressed) break
                            val dx = change.positionChange().x
                            change.consume()
                            val next = (currentRatio() + dx / availableWidth).coerceIn(0.32f, 0.62f)
                            onRatioChange(next)
                        }
                        dragging = false
                        val velocityX = tracker.calculateVelocity().x
                        val target = listOf(0.38f, 0.44f, 0.50f).minByOrNull { abs(it - currentRatio()) } ?: 0.44f
                        settleJob = scope.launch {
                            split.snapTo(currentRatio())
                            split.animateTo(
                                targetValue = target,
                                animationSpec = deskSpring(260f),
                                initialVelocity = (velocityX / availableWidth).coerceIn(-4f, 4f),
                            ) { onRatioChange(value) }
                            onSettled(target)
                        }
                    }
                } else Modifier,
            ),
    ) {
        Box(Modifier.align(Alignment.Center).width(1.dp).fillMaxHeight().background(palette.subtle))
        Box(
            Modifier
                .align(Alignment.Center)
                .width(4.dp)
                .height(42.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(if (dragging) palette.accent else palette.strong),
        )
    }
}

@Composable
private fun PhoneContent(graph: AppGraph, mode: DeskLayoutMode, workbenchOpen: Boolean) {
    Box(Modifier.fillMaxSize()) {
        ChatPane(graph, mode, Modifier.fillMaxSize())
        if (workbenchOpen) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.48f)))
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                WorkbenchPane(
                    graph = graph,
                    modifier = Modifier.fillMaxSize(),
                    terminalPersistent = false,
                )
            }
        }
    }
}