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
    // 串口页自己撑满窗口，数据区随窗口变大。
    if (page == WorkbenchTab.SERIAL) return SerialPage(usb)
    DevicePageColumn {
        when (page) {
            WorkbenchTab.USB -> UsbPanel(usb)
            WorkbenchTab.BLUETOOTH -> BluetoothPanel(usb.radio)
            WorkbenchTab.NETWORK -> NetworkPanel(usb.network)
            else -> com.mio.ports.PortsPanel(graph)
        }
    }
}
