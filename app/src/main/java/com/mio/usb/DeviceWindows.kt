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
            WorkbenchTab.PORTS -> com.mio.ports.PortsPanel(graph)
            else -> SerialPage(usb)
        }
    }
}

@Composable
private fun SerialPage(usb: UsbDevices) {
    val palette = LocalDeskPalette.current
    val devices by usb.devices.collectAsState()
    val sessions by usb.sessions.collectAsState()
    val links by usb.links.collectAsState()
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
        val link = links[device.label]
        if (link != null) SerialMonitor(link, session)
    }
    // 设备已拔出但仍有记录时，可以继续查看和导出。
    for (link in links.values) if (devices.none { it.label == link.label }) key(link.label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(link.label + " · 已断开", Modifier.weight(1f), color = palette.textSecondary)
            TextButton({ usb.links.value -= link.label }) { Text("移除记录") }
        }
        SerialMonitor(link, null)
    }
}
