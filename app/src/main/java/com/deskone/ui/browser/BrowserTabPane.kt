package com.deskone.ui.browser

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.deskone.AppGraph
import com.deskone.core.model.BrowserLoadState
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.EmptyHint
import com.deskone.theme.DeskType

@Composable
fun BrowserTabPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val state by graph.browser.state.collectAsState()
    val active = state.activeTab
    var address by remember(state.activeTabId) { mutableStateOf(active?.url.orEmpty()) }
    var addressFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(active?.url, addressFocused) {
        if (!addressFocused) address = active?.url.orEmpty()
    }

    val viewportSize by graph.browser.viewport.collectAsState()
    Column(modifier.background(palette.base).onPreviewKeyEvent {
        val event = it.nativeKeyEvent
        if (!event.isCtrlPressed) return@onPreviewKeyEvent false
        val zoom = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_EQUALS, android.view.KeyEvent.KEYCODE_PLUS,
            android.view.KeyEvent.KEYCODE_NUMPAD_ADD -> viewportSize.zoom + 10
            android.view.KeyEvent.KEYCODE_MINUS, android.view.KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> viewportSize.zoom - 10
            android.view.KeyEvent.KEYCODE_0, android.view.KeyEvent.KEYCODE_NUMPAD_0 -> 100
            else -> return@onPreviewKeyEvent false
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            graph.browser.setViewport(viewportSize.copy(zoom = zoom.coerceIn(50,200)))
        }
        true
    }) {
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
        Row(
            modifier = Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            DeskIconButton(Icons.Rounded.ArrowBack, "后退", { graph.browser.back() }, enabled = state.canGoBack, size = 30.dp)
            DeskIconButton(Icons.Rounded.ArrowForward, "前进", { graph.browser.forward() }, enabled = state.canGoForward, size = 30.dp)
            ViewportButton(viewportSize, graph.browser::setViewport)
            DeskIconButton(Icons.Rounded.Refresh, "刷新", { graph.browser.reload() }, size = 30.dp)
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
                        graph.browser.navigate(address)
                        addressFocused = false
                        focusManager.clearFocus()
                        keyboard?.hide()
                    }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { addressFocused = it.isFocused },
                )
            }
        }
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
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(palette.base)) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = {
                        val view = graph.browser.requireWebView()
                        (view.parent as? ViewGroup)?.removeView(view)
                        view.setBackgroundColor(bgArgb)
                        view
                    },
                    modifier = Modifier.viewport(viewportSize, constraints),
                    update = { view -> view.setBackgroundColor(bgArgb) },
                    onRelease = {},
                )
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