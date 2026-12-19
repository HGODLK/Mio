package com.deskone.ui.browser

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.deskone.AppGraph
import com.deskone.core.model.BrowserLoadState
import com.deskone.data.browser.BrowserFitMode
import com.deskone.data.browser.BrowserShortcut
import com.deskone.data.browser.BrowserShortcuts
import com.deskone.data.browser.DesktopViewport
import com.deskone.data.browser.DesktopWebViewHost
import com.deskone.motion.deskSpring
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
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
    // 用户手动接管计数：Agent 接管条收起后显示一小段“已接管”提示，随后自动淡出。
    var takeoverTick by remember { mutableIntStateOf(0) }

    /** 用户直接操作浏览器即视为接管：先记录一次接管事件，再停止 Agent 操作。 */
    val takeOver: () -> Unit = {
        if (graph.browserRequests.status.value != null) takeoverTick += 1
        graph.browserRequests.stop()
    }

    LaunchedEffect(active?.url, addressFocused) {
        if (!addressFocused) address = active?.url.orEmpty()
    }
    LaunchedEffect(addressFocusTick) {
        if (addressFocusTick > 0) {
            runCatching { addressFocus.requestFocus() }
            keyboard?.show()
        }
    }
    // 地址栏聚焦反馈：底色与描边平滑过渡；快捷键聚焦时轻微弹一下确认焦点已过去。
    val addressBackground by animateColorAsState(
        targetValue = if (addressFocused) palette.container else palette.low,
        animationSpec = deskTween(180),
        label = "地址栏底色",
    )
    val addressBorder by animateColorAsState(
        targetValue = palette.accent.copy(alpha = if (addressFocused) 0.55f else 0f),
        animationSpec = deskTween(180),
        label = "地址栏描边",
    )
    val addressPulse = remember { Animatable(1f) }
    LaunchedEffect(addressFocusTick) {
        if (addressFocusTick > 0) {
            addressPulse.snapTo(0.985f)
            addressPulse.animateTo(1f, deskSpring(380f, 0.001f))
        }
    }

    // 用户主动修改视口（菜单、Ctrl 快捷键）即视为接管，先停止 Agent 操作。
    val applyViewport: (DesktopViewport) -> Unit = { next ->
        takeOver()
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
                takeOver()
                addressFocusTick += 1
            }
        }
    }
    // 打开视口弹层（分辨率入口或百分比）同样视为用户接管，先停止 Agent 操作。
    val openViewportMenu: (Rect) -> Unit = { anchor ->
        takeOver()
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
        BrowserTabsRow(graph, state.tabs, state.activeTabId)
        // 地址栏工具条按可用宽度自适应：缩放三件套（− 百分比 +）始终常驻；
        // 宽窗格保留“分辨率 · 百分比”入口，中等宽度只留分辨率文案，窄窗格收起独立入口、改由百分比打开同一个弹层。
        BoxWithConstraints(Modifier.fillMaxWidth().height(42.dp)) {
            val toolbarDensity = BrowserToolbarPolicy.densityFor(maxWidth.value)
            val entryLabel = BrowserToolbarPolicy.entryLabel(toolbarDensity, viewport)
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            ) {
                // 用户点击工具栏或地址栏导航即视为接管，先停止 Agent 操作。
                DeskIconButton(Icons.Rounded.ArrowBack, "后退", { takeOver(); graph.browser.back() }, enabled = state.canGoBack, size = 30.dp)
                DeskIconButton(Icons.Rounded.ArrowForward, "前进", { takeOver(); graph.browser.forward() }, enabled = state.canGoForward, size = 30.dp)
                DeskIconButton(Icons.Rounded.Refresh, "刷新", { takeOver(); graph.browser.reload() }, size = 30.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .graphicsLayer {
                            scaleX = addressPulse.value
                            scaleY = addressPulse.value
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(addressBackground)
                        .border(1.dp, addressBorder, RoundedCornerShape(8.dp))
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
                            takeOver()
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
        // 加载进度条：加载中跟随进度，完成后补满再淡出，避免整条突然消失。
        BrowserProgressIndicator(state.loadState, state.progress)
        PilotBar(graph, recoveryTick = takeoverTick)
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
                    host.onUserInteraction = { takeOver() }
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
                    host.onUserInteraction = { takeOver() }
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
            // 空白提示 / 加载失败卡片：只切换轻量覆盖层并淡入淡出，WebView 不重挂、不重排。
            val overlayKind = when {
                state.loadState == BrowserLoadState.ERROR -> BrowserOverlayKind.ERROR
                isBlank -> BrowserOverlayKind.BLANK
                else -> BrowserOverlayKind.NONE
            }
            BrowserStageOverlay(overlayKind, Modifier.fillMaxSize()) { kind ->
                when (kind) {
                    BrowserOverlayKind.BLANK -> Box(Modifier.fillMaxSize().background(palette.base)) {
                        EmptyHint("在上方输入网址开始浏览", Modifier.fillMaxSize())
                    }
                    BrowserOverlayKind.ERROR -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.container)
                                .border(1.dp, palette.danger.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("页面加载失败", color = palette.danger, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(state.errorMessage ?: "未知网络错误", color = palette.textSecondary, fontSize = DeskType.detail)
                            Spacer(Modifier.height(10.dp))
                            BrowserPressBox(
                                onClick = {
                                    takeOver()
                                    graph.browser.reload()
                                },
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)),
                            ) {
                                Text(
                                    "重试",
                                    color = palette.accent,
                                    fontSize = DeskType.detail,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    BrowserOverlayKind.NONE -> Unit
                }
            }
        }
    }
}