package com.mio.ports

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.motion.deskTween
import com.mio.state.WorkbenchTab
import com.mio.state.openDevices
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.chat.copyToClipboard
import com.mio.ui.settings.SettingsField
import com.mio.ui.settings.SettingsReveal
import com.mio.ui.task.TaskAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 本机服务列表；页面可见时每几秒核对一次，关闭页面不影响服务。 */
@Composable
internal fun PortsPanel(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val scope = rememberCoroutineScope()
    val items by graph.ports.items.collectAsState()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { graph.ports.scan(); delay(4000) } }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsField("添加本机服务", input, { input = it; error = null }, Modifier.weight(1f), placeholder = "5173 或 http://localhost:5173", mono = true)
        TaskAction("添加", enabled = input.isNotBlank()) {
            val item = parseManual(input)
            error = when {
                item == null -> "只能添加本机地址或端口"
                !graph.ports.add(item) -> "这是 Mio 的内部端口"
                else -> null
            }
            if (error == null) { input = ""; scope.launch { graph.ports.scan() } }
        }
        TaskAction("刷新") { scope.launch { graph.ports.scan() } }
    }
    error?.let { Text(it, color = palette.danger, fontSize = DeskType.caption) }
    if (items.isEmpty()) Text("还没有发现本机服务。在终端或会话中启动后会显示在这里。", color = palette.textMuted, fontSize = DeskType.detail)
    items.forEach { item -> key(item.endpoint.port) { PortRow(graph, item) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortRow(graph: AppGraph, item: PortItem) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projects by graph.threads.projects.collectAsState()
    var confirming by remember { mutableStateOf(false) }
    val live = item.state == PortState.LISTENING
    val tint by animateColorAsState(when (item.state) { PortState.LISTENING -> palette.cdp; PortState.UNVERIFIED -> palette.approval; PortState.STOPPED -> palette.textMuted }, deskTween(160), label = "端口状态")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${item.endpoint.host}:${item.endpoint.port}", Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.detail, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.state.label, Modifier.padding(end = 6.dp), color = tint, fontSize = DeskType.caption)
        }
        Text(listOfNotNull("TCP", item.endpoint.scheme?.uppercase(), projects.find { it.id == item.project }?.name, item.source.ifBlank { null },
            item.owner?.let { "${it.command}（${it.id.pid}）" } ?: "进程未确认").joinToString(" · "), color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (item.endpoint.wildcard && live) Text("正在向外监听，同一网络内的设备可能可以访问", color = palette.approval, fontSize = DeskType.caption)
        item.conflict?.let { Text("$it 启动失败：端口已被占用", color = palette.danger, fontSize = DeskType.caption) }
        FlowRow(Modifier.offset(x = (-10).dp)) {
            if (live) TaskAction(if (item.endpoint.scheme == null) "作为网页打开" else "打开") {
                graph.browser.newTab(item.endpoint.url)
                graph.shell.selectTab(WorkbenchTab.BROWSER)
            }
            TaskAction("复制地址", palette.textSecondary) { copyToClipboard(context, if (item.endpoint.scheme == null) item.endpoint.url.substringAfter("://") else item.endpoint.url) }
            if (item.terminal != null) TaskAction("打开终端", palette.textSecondary) {
                item.project?.takeIf { it != graph.threads.selectedProjectId.value }?.let(graph.threads::selectProject)
                graph.pty.switchTerminal(item.terminal)
                graph.shell.openDevices(WorkbenchTab.TERMINAL)
            }
            if (item.thread != null) TaskAction("打开会话", palette.textSecondary) { graph.threads.selectThread(item.thread); graph.shell.revealChat() }
            if (live && item.managed && !confirming) TaskAction("停止", palette.danger) { confirming = true }
            if (!live || item.manual) TaskAction("移除", palette.textSecondary) { graph.ports.remove(item.endpoint.port) }
        }
        SettingsReveal(confirming) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("将结束 ${item.owner?.command.orEmpty()}，连接到它的页面会断开。", Modifier.weight(1f), color = palette.textSecondary, fontSize = DeskType.caption)
                TaskAction("取消", palette.textSecondary) { confirming = false }
                TaskAction("确认停止", palette.danger) {
                    confirming = false
                    scope.launch { graph.ports.stop(item)?.let(graph.shell::showToast); delay(400); graph.ports.scan() }
                }
            }
        }
    }
}
