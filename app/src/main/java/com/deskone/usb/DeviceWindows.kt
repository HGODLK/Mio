package com.deskone.usb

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
import com.deskone.theme.*
import com.deskone.ui.components.DeskModalDialog
import com.deskone.ui.components.GlassPrompt

@Composable
internal fun DeviceWindows(usb: UsbDevices) {
    val open by usb.visible.collectAsState()
    val request by usb.approval.collectAsState()
    val palette = LocalDeskPalette.current
    if (open) DeskModalDialog({ usb.visible.value = false }, Modifier.widthIn(max = 540.dp).fillMaxWidth(.94f)) { close ->
        val devices by usb.devices.collectAsState()
        val sessions by usb.sessions.collectAsState()
        val message by usb.message.collectAsState()
        val busy by usb.busy.collectAsState()
        LaunchedEffect(Unit) { usb.refresh() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("设备", Modifier.weight(1f), color = palette.textPrimary, style = MaterialTheme.typography.titleLarge)

            TextButton(close) { Text("完成") }
        }
        var tab by remember { mutableIntStateOf(0) }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            listOf("USB","局域网","蓝牙").forEachIndexed { i, label ->
                FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(label) })
            }
        }
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(key(tab) { rememberScrollState() }), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (tab) {
                1 -> { NetworkPanel(usb.network); return@Column }
                2 -> { BluetoothPanel(usb.radio); return@Column }
            }
            UsbPanel(usb)
            if (message.isNotBlank()) Text(message, color = palette.danger)
            if (devices.isNotEmpty()) Text("串口监视器", color = palette.textSecondary)
            for (device in devices) key(device.key) {
                val session = sessions[device.key]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(device.label, Modifier.weight(1f), color = palette.textPrimary)
                    TextButton({
                        if (session == null) usb.connect(device, com.deskone.state.WorkbenchPreferences.baud) else usb.disconnect(device.key)
                    }, enabled = device.key !in busy) { Text(if (session == null) "连接" else "断开") }
                }
                if (session != null) SerialMonitor(session)
            }
        }
    }
    request?.let { pending ->
        key(pending) {
            GlassPrompt({ pending.answer.complete(false) },
                title = { Text("允许容器访问设备？") },
                text = { Text(pending.label + "\n请核对正在运行的命令，只允许你发起的操作。") },
                confirmButton = { close -> TextButton({ pending.answer.complete(true); close() }) { Text("仅允许本次") } },
                dismissButton = { close -> TextButton(close) { Text("拒绝") } })
        }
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
            modifier = com.deskone.ui.components.BoundsReporter { anchor = it }) { Text("$baud bps ⌄") }
        com.deskone.ui.components.AnchoredPopup(menu && !active, { menu = false }, anchor, Modifier.width(164.dp)) {
            com.deskone.ui.chat.PopupCard {
                speeds.forEach { value ->
                    com.deskone.ui.chat.PopupOption("$value bps", null, value == baud) {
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
        TextButton({ com.deskone.ui.chat.copyToClipboard(context, command) }) { Text("复制命令") }
    }
    SelectionContainer {
        Text(command, fontFamily = MonoFamily, color = palette.textPrimary, fontSize = DeskType.caption)
    }
    TextButton({ com.deskone.ui.chat.copyToClipboard(context, session.command + " pty " + baud) }) {
        Text("复制虚拟串口命令")
    }
}
