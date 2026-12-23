package com.mio.ui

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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mio.ui.components.DeskToast
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mio.AppContainer
import com.mio.AppGraph
import com.mio.ui.command.handleShortcut
import com.mio.core.model.DeskLayoutMode
import com.mio.core.model.UiScalePolicy
import com.mio.motion.deskTween
import com.mio.theme.DeskOneTheme
import com.mio.theme.LocalDeskPalette
import com.mio.state.initialization.AgentInitializationState
import com.mio.ui.startup.StartupGate
import com.mio.ui.chat.ChatPane
import com.mio.ui.settings.SettingsDialog
import com.mio.ui.sidebar.SidebarOverlay
import com.mio.ui.workbench.WorkbenchPane
import com.mio.theme.DeskType
import com.mio.state.toolVisible

/**
 * 当前整体界面缩放档位（80..130，默认 100）。
 *
 * 自定义 CompositionLocal 会从父 composition 继承进 Compose Dialog/Popup 的独立窗口，
 * 而 LocalDensity 会被窗口自带的 AndroidComposeView 按设备配置重写，
 * 所以独立窗口内容要靠它重新套用缩放。
 */
internal val LocalUiScalePercent = staticCompositionLocalOf { UiScalePolicy.DEFAULT_PERCENT }

/**
 * 把真实设备密度乘上界面缩放比例；只放大 density，不改 fontScale。
 * sp 的像素值 = density × fontScale，因此 dp 与 sp 会同比放大，字号不会被 fontScale 二次缩放。
 */
internal fun scaledDeskDensity(baseDensity: Density, percent: Int): Density =
    Density(baseDensity.density * UiScalePolicy.scale(percent), baseDensity.fontScale)

/**
 * 在 Compose 内容外层套用整体界面缩放（dp/sp/控件一起按百分比变化；按目标密度一次排版，缩放只作短时视觉衔接）。
 *
 * 必须在“尚未缩放”的父级读取 LocalDensity，所以每个窗口的内容最外层只调用一次；嵌套调用会叠加缩放。
 * - Activity 主树：由 [DeskOneApp] 在最外层统一调用。
 * - Compose Dialog / Popup：各自是独立的 AndroidComposeView 窗口，会把 LocalDensity 重置为设备原始值，
 *   根层 provider 包不到它们的内容；需在 Dialog/Popup 内容最外层再调用一次。
 *   百分比默认沿用父 composition 继承下来的 [LocalUiScalePercent]，各弹窗无需自己再查设置。
 */
@Composable
internal fun ProvideUiScaleDensity(
    percent: Int = LocalUiScalePercent.current,
    content: @Composable () -> Unit,
) {
    val clampedPercent = UiScalePolicy.clamp(percent)
    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, clampedPercent) { scaledDeskDensity(baseDensity, clampedPercent) }
    CompositionLocalProvider(
        LocalDensity provides scaledDensity,
        LocalUiScalePercent provides clampedPercent,
    ) {
        val scale = androidx.compose.animation.core.animateFloatAsState(
            clampedPercent.toFloat(), deskTween(220), label = "界面缩放",
        )
        Box(Modifier.graphicsLayer {
            scaleX = scale.value / clampedPercent
            scaleY = scaleX
        }, propagateMinConstraints = true) { content() }
    }
}

@Composable
fun DeskOneApp(container: AppContainer) {
    val launchStart = remember { android.os.SystemClock.uptimeMillis() }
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
        val uiScalePercent by graph.features.uiScalePercent.collectAsStateWithLifecycle()
        var startupSettingsOpen by remember { mutableStateOf(false) }
        // 布局断点必须在未缩放的密度下测量：LocalDensity.density 放大后 BoxWithConstraints 的 maxWidth/maxHeight
        // 会变成“真实 dp ÷ 缩放比例”，130% 时会把平板误判成手机。这里先在未缩放的顶层取得真实窗口尺寸并算出
        // mode，再在内部提供缩放后的 LocalDensity 给实际 UI（启动门禁、工作台、抽屉、设置都走同一套缩放）。
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val mode = DeskLayoutMode.from(maxWidth, maxHeight)
            ProvideUiScaleDensity(uiScalePercent) {
                DeskOneTheme(forceLight = themeSetting) {
                    Box(Modifier.fillMaxSize()) {
                        StartupGate(
                            graph = graph,
                            launchStart = launchStart,
                            state = initState,
                            revealed = revealed,
                            slowHint = slowHint,
                            light = light,
                            onRetry = { graph.initialization.retry() },
                            onOpenSettings = {
                                if (!revealed) startupSettingsOpen = true
                                graph.shell.openSettings(com.mio.state.SettingsSection.MODELS)
                            },
                            onViewLogs = {
                                if (!revealed) startupSettingsOpen = true
                                graph.shell.openRuntimeLogs()
                            },
                            onCancel = { graph.initialization.cancel() },
                            onRevealed = { graph.initialization.markRevealed() },
                        ) {
                            com.mio.ui.permission.GateActionsHost(graph) {
                                FileDragHost(graph) { DeskOneReady(graph = graph, lightTheme = light, mode = mode) }
                            }
                            com.mio.usb.DeviceWindows(graph)
                        }
                        com.mio.ui.exit.ExitDialog(graph)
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
            }
        }
    } else {
        val systemDark = isSystemInDarkTheme()
        val prefLight = container.preferences.themeLight
        val light = prefLight ?: !systemDark
        // graph 尚未就绪时读不到 StateFlow，直接读持久化档位，让启动占位/初始化失败卡片也按同一比例显示。
        val placeholderScale = remember { container.preferences.uiScalePercent }
        ProvideUiScaleDensity(placeholderScale) {
            DeskOneTheme(forceLight = prefLight) {
                StartupPlaceholder(launchStart, error = boot.error, light = light, onRetry = container::retry)
            }
        }
    }
}

@Composable
private fun StartupPlaceholder(launchStart: Long, error: String?, light: Boolean, onRetry: () -> Unit) {
    val palette = LocalDeskPalette.current
    val mask = com.mio.ui.startup.launchBackground(light)
    Box(Modifier.fillMaxSize().background(mask), contentAlignment = Alignment.Center) {
        if (error == null) com.mio.ui.startup.MioLaunch(launchStart, light, "正在加载工作区")
        else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).background(palette.base).padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Text("Mio 初始化失败", color = palette.danger, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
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
private fun DeskOneReady(graph: AppGraph, lightTheme: Boolean, mode: DeskLayoutMode) {
    com.mio.ui.browser.BrowserRequestListener(graph)
    com.mio.ui.components.NetworkFeedback(graph)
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

    val drawer = androidx.compose.runtime.remember { com.mio.motion.DrawerMotion(shell.sidebarOpen) }
    drawer.Follow(shell.sidebarOpen)
    Box(Modifier.fillMaxSize().background(palette.lowest)
        .then(drawer.gestures(shell.sidebarOpen, graph.shell::setSidebar)).onPreviewKeyEvent { graph.handleShortcut(it.nativeKeyEvent, view.findFocus() is com.termux.view.TerminalView) }) {
        LaunchedEffect(mode.ratio) { graph.shell.onLayoutMode(mode) }

        val overlayOpen = shell.sidebarOpen
        val phoneWorkbench = !mode.workbenchDocked && shell.toolVisible
        BackHandler(enabled = shell.settingsOpen || overlayOpen || phoneWorkbench) {
            when {
                shell.settingsOpen -> graph.shell.closeSettings()
                overlayOpen -> graph.shell.setSidebar(false)
                phoneWorkbench -> graph.shell.setWorkbench(false)
            }
        }

        com.mio.ui.components.WindowScene(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), body = {
            if (mode.workbenchDocked) com.mio.ui.workbench.PaneGrid(graph, mode)
            else PhoneContent(graph, mode, workbenchOpen = shell.toolVisible)
        }) {
            SidebarOverlay(graph, progress = drawer, onDismiss = { graph.shell.setSidebar(false) })
            DeskToast(shell.toast)
            com.mio.tools.ToolApproval(graph)
            com.mio.ui.workbench.WindowOverflow(graph)
            if (shell.reviewOpen) com.mio.ui.git.ChangeReviewDialog(graph)
            if (shell.filesOpen) FileChooser(graph, { graph.shell.setFiles(false) })
            if (shell.commandsOpen) CommandPalette(graph)
            com.mio.ui.command.CommandConfirm()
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
