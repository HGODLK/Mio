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
