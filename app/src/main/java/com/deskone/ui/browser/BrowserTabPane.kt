package com.deskone.ui.browser

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.deskone.AppGraph
import com.deskone.core.model.BrowserLoadState
import com.deskone.data.browser.BrowserFitMode
import com.deskone.data.browser.BrowserShortcut
import com.deskone.data.browser.BrowserShortcuts
import com.deskone.data.browser.DesktopViewport
import com.deskone.data.browser.DesktopWebViewHost
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.EmptyHint

@Composable
fun BrowserTabPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val state by graph.browser.state.collectAsState()
    val active = state.activeTab
    val viewport by graph.browser.viewport.collectAsState()
    val layout by graph.browser.layout.collectAsState()
    // 浏览器视口按物理像素布局（移动模式的 CSS 像素换算、渲染缓冲和截图坐标都依赖 density）：
    // 必须用设备真实 density，不能用被界面缩放改写后的 LocalDensity，否则界面缩放会改变网页视口。
    val density = LocalContext.current.resources.displayMetrics.density
    var address by remember(state.activeTabId) { mutableStateOf(active?.url.orEmpty()) }
    var addressFocused by remember { mutableStateOf(false) }
    var addressFocusTick by remember { mutableIntStateOf(0) }
    val addressFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 分辨率入口与常驻缩放百分比共用同一个视口弹层的展开状态和锚点。
    var viewportMenuOpen by remember { mutableStateOf(false) }
    var viewportMenuAnchor by remember { mutableStateOf(Rect.Zero) }

    LaunchedEffect(active?.url, addressFocused) {
        if (!addressFocused) address = active?.url.orEmpty()
    }
    LaunchedEffect(addressFocusTick) {
        if (addressFocusTick > 0) {
            runCatching { addressFocus.requestFocus() }
            keyboard?.show()
        }
    }

    // 用户主动修改视口（菜单、Ctrl 快捷键）即视为接管，先停止 Agent 操作。
    val applyViewport: (DesktopViewport) -> Unit = { next ->
        graph.browserRequests.stop()
        graph.browser.setViewport(next)
    }
    val handleShortcut: (BrowserShortcut) -> Unit = { shortcut ->
        val current = graph.browser.viewport.value
        when (shortcut) {
            BrowserShortcut.ZOOM_IN -> applyViewport(current.stepZoom(1))
            BrowserShortcut.ZOOM_OUT -> applyViewport(current.stepZoom(-1))
            BrowserShortcut.RESET_ZOOM -> applyViewport(current.withZoom(100))
            BrowserShortcut.RELOAD -> graph.browser.reload()
            BrowserShortcut.FOCUS_ADDRESS -> {
                graph.browserRequests.stop()
                addressFocusTick += 1
            }
        }
    }
    // 打开视口弹层（分辨率入口或百分比）同样视为用户接管，先停止 Agent 操作。
    val openViewportMenu: (Rect) -> Unit = { anchor ->
        graph.browserRequests.stop()
        viewportMenuAnchor = anchor
        viewportMenuOpen = true
    }

    Column(
        modifier
            .background(palette.base)
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val shortcut = BrowserShortcuts.resolve(
                    keyCode = native.keyCode,
                    ctrl = native.isCtrlPressed,
                    alt = native.isAltPressed,
                    shift = native.isShiftPressed,
                ) ?: return@onPreviewKeyEvent false
                if (native.action == KeyEvent.ACTION_DOWN) {
                    val repeatable = shortcut == BrowserShortcut.ZOOM_IN ||
                        shortcut == BrowserShortcut.ZOOM_OUT || shortcut == BrowserShortcut.RESET_ZOOM
                    if (repeatable || native.repeatCount == 0) handleShortcut(shortcut)
                }
                // 只消费本模块处理的快捷键；Ctrl+C/V/A 等返回 false 交给输入框/WebView 原生处理。
                true
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(34.dp).background(palette.low).horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            state.tabs.forEach { tab ->
                val selected = tab.id == state.activeTabId
                Row(
                    modifier = Modifier
                        .height(27.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) palette.high else Color.Transparent)
                        .clickable { graph.browser.selectTab(tab.id) }
                        .padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        tab.title.ifBlank { "新标签页" },
                        color = if (selected) palette.textPrimary else palette.textMuted,
                        fontSize = DeskType.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(104.dp),
                    )
                    DeskIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "关闭标签",
                        onClick = { graph.browser.closeTab(tab.id) },
                        size = 22.dp,
                        iconSize = 12.dp,
                    )
                }
            }
            DeskIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "新建标签页",
                onClick = { graph.browser.newTab() },
                size = 26.dp,
                iconSize = 15.dp,
            )
        }
        // 地址栏工具条按可用宽度自适应：缩放三件套（− 百分比 +）始终常驻；
        // 宽窗格保留“分辨率 · 百分比”入口，中等宽度只留分辨率文案，窄窗格收起独立入口、改由百分比打开同一个弹层。
        BoxWithConstraints(Modifier.fillMaxWidth().height(42.dp)) {
            val toolbarDensity = BrowserToolbarPolicy.densityFor(maxWidth.value)
            val entryLabel = BrowserToolbarPolicy.entryLabel(toolbarDensity, viewport)
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // 用户点击工具栏或地址栏导航即视为接管，先停止 Agent 操作。
                DeskIconButton(Icons.Rounded.ArrowBack, "后退", { graph.browserRequests.stop(); graph.browser.back() }, enabled = state.canGoBack, size = 30.dp)
                DeskIconButton(Icons.Rounded.ArrowForward, "前进", { graph.browserRequests.stop(); graph.browser.forward() }, enabled = state.canGoForward, size = 30.dp)
                DeskIconButton(Icons.Rounded.Refresh, "刷新", { graph.browserRequests.stop(); graph.browser.reload() }, size = 30.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.low)
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = address,
                        onValueChange = { address = it },
                        singleLine = true,
                        textStyle = TextStyle(color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily),
                        cursorBrush = SolidColor(palette.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            graph.browserRequests.stop()
                            graph.browser.navigate(address)
                            addressFocused = false
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(addressFocus)
                            .onFocusChanged { addressFocused = it.isFocused },
                    )
                }
                // 常驻缩放按钮：− / 当前百分比 / +。点 −/+ 先 stop 接管再按预设档位 stepZoom；
                // 点百分比打开原视口弹层（分辨率、显示方式、预设缩放、恢复默认都保留）。
                BrowserZoomControl(
                    zoom = viewport.zoom,
                    onStep = { direction -> applyViewport(graph.browser.viewport.value.stepZoom(direction)) },
                    onOpenMenu = openViewportMenu,
                )
                if (entryLabel != null) {
                    ViewportMenuButton(label = entryLabel, onOpen = openViewportMenu)
                }
            }
        }
        ViewportMenuPopup(
            expanded = viewportMenuOpen,
            anchorBounds = viewportMenuAnchor,
            viewport = viewport,
            onDismiss = { viewportMenuOpen = false },
            onApply = applyViewport,
        )
        if (state.loadState == BrowserLoadState.LOADING) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(palette.low)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .graphicsLayer {
                            scaleX = state.progress.coerceIn(0f, 1f)
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                        }
                        .background(palette.accent),
                )
            }
        } else {
            DeskDivider()
        }
        PilotBar(graph)
        val bgArgb = palette.base.toArgb()
        val isBlank = active?.url.isNullOrBlank() || active?.url == "about:blank"
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(palette.base)
                .onSizeChanged { graph.browser.setDisplayArea(it.width, it.height, density) },
        ) {
            // 原生宿主 + 真实 WebView：只做一次原生子视图缩放；不再对 AndroidView 外层 requiredSize / graphicsLayer。
            AndroidView(
                factory = { context ->
                    val host = DesktopWebViewHost(context)
                    host.attach(graph.browser.requireWebView())
                    host.onUserInteraction = { graph.browserRequests.stop() }
                    host.onPanBy = { dx, dy -> graph.browser.panBy(dx, dy) }
                    host.onPlanApplied = { applied -> graph.browser.onHostApplied(applied) }
                    host.onShortcut = { shortcut ->
                        handleShortcut(shortcut)
                        true
                    }
                    host.applyBackground(bgArgb)
                    layout?.let { host.apply(it) }
                    host
                },
                modifier = Modifier.fillMaxSize(),
                update = { host ->
                    host.onUserInteraction = { graph.browserRequests.stop() }
                    host.onPanBy = { dx, dy -> graph.browser.panBy(dx, dy) }
                    host.onPlanApplied = { applied -> graph.browser.onHostApplied(applied) }
                    host.onShortcut = { shortcut ->
                        handleShortcut(shortcut)
                        true
                    }
                    host.applyBackground(bgArgb)
                    layout?.let { host.apply(it) }
                },
                onRelease = { host -> host.release() },
            )
            val currentLayout = layout
            if (currentLayout != null && currentLayout.settings.fitMode == BrowserFitMode.ACTUAL_SIZE) {
                BrowserPanScrollbars(currentLayout) { x, y -> graph.browser.setPan(x, y) }
            }
            if (isBlank && state.loadState != BrowserLoadState.ERROR) {
                Box(Modifier.fillMaxSize().background(palette.base)) {
                    EmptyHint("在上方输入网址开始浏览", Modifier.fillMaxSize())
                }
            }
            if (state.loadState == BrowserLoadState.ERROR) {
                Column(
                    modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(palette.container).border(1.dp, palette.danger.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("页面加载失败", color = palette.danger, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(state.errorMessage ?: "未知网络错误", color = palette.textSecondary, fontSize = DeskType.detail)
                    Spacer(Modifier.height(10.dp))
                    Text("重试", color = palette.accent, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { graph.browser.reload() }.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
    }
}
