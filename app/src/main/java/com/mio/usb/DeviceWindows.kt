package com.mio.usb

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.theme.*
import com.mio.state.WorkbenchTab
import com.mio.ui.workbench.DevicePageColumn

/** 设备访问请求的授权面板。 */
@Composable
internal fun DeviceWindows(graph: com.mio.AppGraph) {
    val usb = graph.agent.usb
    val request by usb.approvals.pending.collectAsState()
    request?.let { pending ->
        key(pending) {
            DeviceApprovalPrompt(usb.approvals, pending) { graph.shell.openSettings(com.mio.state.SettingsSection.PERMISSIONS) }
        }
    }
}

/** “终端与设备”里的单个设备页，合并显示与独立窗口共用。 */
@Composable
internal fun DevicePage(graph: com.mio.AppGraph, page: WorkbenchTab) {
    val usb = graph.agent.usb
    LaunchedEffect(page) { usb.refresh() }
    DevicePageColumn {
        when (page) {
            WorkbenchTab.USB -> UsbPanel(usb)
            WorkbenchTab.BLUETOOTH -> BluetoothPanel(usb.radio)
            WorkbenchTab.NETWORK -> NetworkPanel(usb.network)
            else -> SerialPage(usb)
        }
    }
}

@Composable
private fun SerialPage(usb: UsbDevices) {
    val palette = LocalDeskPalette.current
    val devices by usb.devices.collectAsState()
    val sessions by usb.sessions.collectAsState()
    val message by usb.message.collectAsState()
    val busy by usb.busy.collectAsState()
    if (message.isNotBlank()) Text(message, color = palette.danger)
    if (devices.isEmpty()) Text("未发现串口设备，请检查数据线和 OTG。", color = palette.textSecondary, fontSize = DeskType.detail)
    for (device in devices) key(device.key) {
        val session = sessions[device.key]
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(device.label, Modifier.weight(1f), color = palette.textPrimary)
            TextButton({
                if (session == null) usb.connect(device, com.mio.state.WorkbenchPreferences.baud) else usb.disconnect(device.key)
            }, enabled = device.key !in busy) { Text(if (session == null) "连接" else "断开") }
        }
        if (session != null) SerialMonitor(session)
    }
}

@Composable
private fun SerialMonitor(session: SerialSession) {
    val palette = LocalDeskPalette.current
    val baud by session.speed.collectAsState()
    val log by session.monitor.collectAsState()
    val active by session.active.collectAsState()
    val status by session.status.collectAsState()
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val speeds = listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (active) "容器读写中" else "串口监视器", Modifier.weight(1f), color = palette.textSecondary)
        TextButton({ menu = true }, enabled = !active,
            modifier = com.mio.ui.components.BoundsReporter { anchor = it }) { Text("$baud bps ⌄") }
        com.mio.ui.components.AnchoredPopup(menu && !active, { menu = false }, anchor, Modifier.width(164.dp)) {
            com.mio.ui.chat.PopupCard {
                speeds.forEach { value ->
                    com.mio.ui.chat.PopupOption("$value bps", null, value == baud) {
                        menu = false
                        session.changeSpeed(scope, value)
                    }
                }
            }
        }
        TextButton({ session.monitor.value = "" }) { Text("清空") }
    }
    if (status.isNotEmpty()) Text(status, color = palette.danger)
    LaunchedEffect(log) { if (!scroll.isScrollInProgress) scroll.scrollTo(scroll.maxValue) }
    SelectionContainer {
        Text(log.ifBlank { "等待串口输出…" }, Modifier.fillMaxWidth().height(156.dp)
            .background(palette.subtle, RoundedCornerShape(12.dp)).padding(10.dp).verticalScroll(scroll),
            fontFamily = MonoFamily, fontSize = DeskType.caption, color = palette.textPrimary)
    }
    val command = session.command + " monitor " + baud
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("容器串口终端 · Ctrl+] 退出", Modifier.weight(1f), color = palette.textSecondary, fontSize = DeskType.detail)
        TextButton({ com.mio.ui.chat.copyToClipboard(context, command) }) { Text("复制命令") }
    }
    SelectionContainer {
        Text(command, fontFamily = MonoFamily, color = palette.textPrimary, fontSize = DeskType.caption)
    }
    TextButton({ com.mio.ui.chat.copyToClipboard(context, session.command + " pty " + baud) }) {
        Text("复制虚拟串口命令")
    }
}
