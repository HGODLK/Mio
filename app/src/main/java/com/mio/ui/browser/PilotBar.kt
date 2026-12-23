package com.mio.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mio.AppGraph
import com.mio.data.browser.PilotStatus
import com.mio.engine.files.GuestFiles
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.settings.SettingsChoice
import kotlinx.coroutines.delay

@Composable
internal fun BrowserRequestListener(graph: AppGraph) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    LaunchedEffect(graph, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            graph.browserRequests.listen(graph, GuestFiles.rootfs(context))
        }
    }
}

/**
 * Agent 操作浏览器时的接管条：
 * - 出现/收起走可中断的高度折叠 + 淡入，收起后不占高度；
 * - 用户点“接管/拒绝”或在工具栏、网页上直接操作后，同一位置短暂显示“已接管操作”提示并自动淡出。
 * 只动轻量状态条，不触碰原生 WebView。
 */
@Composable
internal fun PilotBar(graph: AppGraph, recoveryTick: Int = 0) {
    val requests = graph.browserRequests
    val status by requests.status.collectAsState()
    // 收起动画期间继续显示最后一份状态，避免内容在淡出中途突然消失。
    var retained by remember { mutableStateOf<PilotStatus?>(null) }
    SideEffect { if (status != null) retained = status }
    // 接管后的短暂提示：外部工具栏操作通过 recoveryTick 触发，条内按钮通过 noticeEpoch 触发。
    var noticeEpoch by remember { mutableIntStateOf(0) }
    var noticeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(recoveryTick) { if (recoveryTick > 0) noticeEpoch += 1 }
    LaunchedEffect(noticeEpoch) {
        if (noticeEpoch <= 0) return@LaunchedEffect
        noticeVisible = true
        delay(1400)
        noticeVisible = false
    }
    BrowserFadeCollapse(visible = status != null, modifier = Modifier.fillMaxWidth()) {
        val current = status ?: retained ?: return@BrowserFadeCollapse
        val palette = LocalDeskPalette.current
        Column(
            Modifier.fillMaxWidth().background(palette.accentSoft).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (current.pending) "Agent 请求使用浏览器" else "Agent · " + current.action,
                    Modifier.weight(1f),
                    color = palette.textPrimary,
                    fontSize = DeskType.body,
                )
                SettingsChoice(if (current.pending) "拒绝" else "接管", false, {
                    requests.stop()
                    if (!current.pending) graph.browser.requireWebView().stopLoading()
                    noticeEpoch += 1
                })
                if (current.pending) SettingsChoice("允许本轮", true, requests::allow)
            }
            if (current.pending) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsChoice("本会话无需询问", false, requests::allowConversation)
                    SettingsChoice("权限设置", false, { graph.shell.openSettings(com.mio.state.SettingsSection.PERMISSIONS) })
                }
                Text(
                    current.title + " · " + current.action + " " + current.url,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = palette.textPrimary,
                    fontSize = DeskType.detail,
                )
                Text(
                    "允许在当前网页读取、截图、调整视口与缩放、点击和输入。直接操作网页或点“接管”会立即停止 Agent。敏感操作请接管。",
                    color = palette.textSecondary,
                    fontSize = DeskType.caption,
                )
            }
        }
    }
    BrowserFadeCollapse(visible = noticeVisible, modifier = Modifier.fillMaxWidth()) {
        val palette = LocalDeskPalette.current
        Row(
            Modifier.fillMaxWidth().background(palette.high).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "已接管操作 · Agent 已停止",
                color = palette.textSecondary,
                fontSize = DeskType.caption,
            )
        }
    }
}