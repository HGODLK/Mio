package com.deskone.ui.browser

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
import com.deskone.AppGraph
import com.deskone.engine.files.GuestFiles
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.settings.SettingsChoice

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

@Composable
internal fun PilotBar(graph: AppGraph) {
    val requests = graph.browserRequests
    val status by requests.status.collectAsState()
    val current = status ?: return
    val palette = LocalDeskPalette.current
    Column(Modifier.fillMaxWidth().background(palette.accentSoft).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (current.pending) "Agent 请求使用浏览器" else "Agent · " + current.action,
                Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.body)
            SettingsChoice(if (current.pending) "拒绝" else "接管", false, {
                requests.stop()
                if (!current.pending) graph.browser.requireWebView().stopLoading()
            })
            if (current.pending) SettingsChoice("允许本轮", true, requests::allow)
        }
        if (current.pending) {
            Text(current.title + " · " + current.action + " " + current.url, maxLines = 2,
                overflow = TextOverflow.Ellipsis, color = palette.textPrimary, fontSize = DeskType.detail)
            Text("允许在当前标签页读取、截图、调整视口与缩放、点击和输入。直接操作网页或点“接管”会立即停止 Agent。敏感操作请接管。", color = palette.textSecondary, fontSize = DeskType.caption)
        }
    }
}
