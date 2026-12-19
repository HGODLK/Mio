package com.deskone.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deskone.AppContainer
import com.deskone.AppGraph
import com.deskone.core.model.DeskLayoutMode
import com.deskone.motion.deskTween
import com.deskone.theme.DeskOneTheme
import com.deskone.theme.LocalDeskPalette
import com.deskone.state.initialization.AgentInitializationState
import com.deskone.ui.startup.StartupGate
import com.deskone.ui.chat.ChatPane
import com.deskone.ui.settings.SettingsDialog
import com.deskone.ui.sidebar.SidebarOverlay
import com.deskone.ui.workbench.WorkbenchPane
import com.deskone.theme.DeskType

@Composable
fun DeskOneApp(container: AppContainer) {
    val boot by container.bootstrap.collectAsStateWithLifecycle()
    val graph = container.graph
    if (boot.ready && graph != null) {
        val themeSetting by graph.settings.themeLight.collectAsStateWithLifecycle()
        val systemDark = isSystemInDarkTheme()
        val light = themeSetting ?: !systemDark
        val initState by graph.initialization.state.collectAsStateWithLifecycle()
        val revealed by graph.initialization.revealed.collectAsStateWithLifecycle()
        val slowHint by graph.initialization.slowHint.collectAsStateWithLifecycle()
        val shell by graph.shell.state.collectAsStateWithLifecycle()
        var startupSettingsOpen by remember { mutableStateOf(false) }
        DeskOneTheme(forceLight = themeSetting) {
            Box(Modifier.fillMaxSize()) {
                StartupGate(
                    state = initState,
                    revealed = revealed,
                    slowHint = slowHint,
                    light = light,
                    onRetry = { graph.initialization.retry() },
                    onOpenSettings = {
                        if (!revealed && initState is AgentInitializationState.Failed) startupSettingsOpen = true
                        graph.shell.openSettings(com.deskone.state.SettingsSection.MODELS)
                    },
                    onViewLogs = {
                        if (!revealed && initState is AgentInitializationState.Failed) startupSettingsOpen = true
                        graph.shell.openRuntimeLogs()
                    },
                    onCancel = { graph.initialization.cancel() },
                    onRevealed = { graph.initialization.markRevealed() },
                ) {
                    DeskOneReady(graph = graph, lightTheme = light)
                }
                // 初始化失败时工作台尚未挂载，设置仍要能盖在遮罩上打开；修复后关闭设置会自动重试。
                if (startupSettingsOpen && !revealed) {
                    SettingsDialog(graph = graph, onDismiss = {
                        startupSettingsOpen = false
                        graph.shell.closeSettings()
                        graph.initialization.retry()
                    })
                }
            }
        }
    } else {
        val systemDark = isSystemInDarkTheme()
        val prefLight = container.preferences.themeLight
        val light = prefLight ?: !systemDark
        DeskOneTheme(forceLight = prefLight) {
            StartupPlaceholder(error = boot.error, light = light, onRetry = container::retry)
        }
    }
}

@Composable
private fun StartupPlaceholder(error: String?, light: Boolean, onRetry: () -> Unit) {
    val palette = LocalDeskPalette.current
    val mask = if (light) Color(0xFFF7F8FA) else Color(0xFF121314)
    Box(Modifier.fillMaxSize().background(mask), contentAlignment = Alignment.Center) {
        if (error != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).background(palette.base).padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Text("DeskOne 初始化失败", color = palette.danger, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                Text(error, color = palette.textSecondary, fontSize = DeskType.detail, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp))
                Text(
                    "重试",
                    color = palette.onAccent,
                    fontSize = DeskType.detail,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(palette.accent).clickable(onClick = onRetry).padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun DeskOneReady(graph: AppGraph, lightTheme: Boolean) {
    com.deskone.ui.browser.BrowserRequestListener(graph)
    val palette = LocalDeskPalette.current
    val view = LocalView.current
    val shell by graph.shell.state.collectAsStateWithLifecycle()

    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null && !view.isInEditMode) {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightTheme
                isAppearanceLightNavigationBars = lightTheme
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(palette.lowest).onPreviewKeyEvent { graph.handleShortcut(it.nativeKeyEvent) }) {
        val mode = DeskLayoutMode.from(maxWidth, maxHeight)
        LaunchedEffect(mode.ratio) { graph.shell.onLayoutMode(mode) }

        val overlayOpen = shell.sidebarOpen
        val phoneWorkbench = !mode.workbenchDocked && shell.workbenchOpen
        BackHandler(enabled = shell.settingsOpen || overlayOpen || phoneWorkbench) {
            when {
                shell.settingsOpen -> graph.shell.closeSettings()
                overlayOpen -> graph.shell.setSidebar(false)
                phoneWorkbench -> graph.shell.setWorkbench(false)
            }
        }

        com.deskone.ui.components.WindowScene(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), body = {
            if (mode.workbenchDocked) com.deskone.ui.workbench.PaneGrid(graph, mode)
            else PhoneContent(graph, mode, workbenchOpen = shell.workbenchOpen)
        }) {
            SidebarOverlay(graph, onDismiss = { graph.shell.setSidebar(false) })
            shell.toast?.let { toast ->
                Box(Modifier.fillMaxSize().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
                    com.deskone.ui.components.WindowGlass(shape = RoundedCornerShape(14.dp)) {
                        Text(toast.text, color = palette.textPrimary, fontSize = DeskType.detail, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                    }
                }
            }
            if (shell.reviewOpen) com.deskone.ui.git.ChangeReviewDialog(graph)
            if (shell.tasksOpen) AgentTaskBoard(graph)
            if (shell.filesOpen) FileChooser(graph, { graph.shell.setFiles(false) })
            if (shell.commandsOpen) CommandPalette(graph)
            if (shell.settingsOpen) {
                SettingsDialog(graph = graph, onDismiss = { graph.shell.closeSettings() })
            }
        }
    }
}

@Composable
private fun PhoneContent(graph: AppGraph, mode: DeskLayoutMode, workbenchOpen: Boolean) {
    Box(Modifier.fillMaxSize()) {
        ChatPane(graph, mode, Modifier.fillMaxSize())
        AnimatedVisibility(
            visible = workbenchOpen,
            enter = fadeIn(deskTween(200)),
            exit = fadeOut(deskTween(160)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .clickable(interactionSource = null, indication = null) { graph.shell.setWorkbench(false) },
            )
        }
        AnimatedVisibility(
            visible = workbenchOpen,
            enter = slideInHorizontally(deskTween(420)) { it } + fadeIn(deskTween(220)),
            exit = slideOutHorizontally(deskTween(320)) { it } + fadeOut(deskTween(180)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            WorkbenchPane(
                graph = graph,
                modifier = Modifier.fillMaxHeight().fillMaxWidth(0.9f),
            )
        }
    }
}
