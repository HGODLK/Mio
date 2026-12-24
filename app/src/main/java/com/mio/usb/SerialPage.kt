package com.mio.usb

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.state.WorkbenchPreferences
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.*
import com.mio.ui.task.TaskAction
import com.mio.ui.task.TaskPick

private val speeds = listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600)

/** 串口页：顶部选设备并连接，中间数据区撑满，底部发送。一次只显示一台设备。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SerialPage(usb: UsbDevices) {
    val devices by usb.devices.collectAsState()
    val sessions by usb.sessions.collectAsState()
    val links by usb.links.collectAsState()
    val message by usb.message.collectAsState()
    val choice by usb.chosen.collectAsState()
    val entries = remember(devices, sessions, links) { serialEntries(devices.map { it.key to it.label }, sessions.keys, links.keys) }
    val entry = pickSerial(entries, choice)
    val session = entry?.let { sessions[it.key] }
    val link = entry?.let { links[it.label] }
    val density = LocalDensity.current
    var low by remember { mutableStateOf(false) }
    // 软键盘弹出后空间紧张时，先让出设备栏，留给数据和输入框。
    val typing = low && session != null && WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize().onSizeChanged { low = it.height < with(density) { 280.dp.toPx() } }.padding(horizontal = 12.dp, vertical = 6.dp)) {
        SpringReveal(entry != null && !typing) { if (entry != null) SerialDeviceBar(usb, entries, entry, session) }
        SerialNotice(message, danger = true)
        when {
            entry == null -> SerialHint("未发现串口设备", "请检查数据线和 OTG，插入后会自动出现")
            link == null -> SerialHint("尚未连接", "点右上角“连接”开始接收数据")
            else -> key(link) { SerialMonitor(link, session, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ColumnScope.SerialHint(title: String, detail: String) {
    val palette = LocalDeskPalette.current
    Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = palette.textSecondary, fontSize = DeskType.body)
        Text(detail, color = palette.textMuted, fontSize = DeskType.caption, textAlign = TextAlign.Center)
    }
}

/** 出错或串口被占用时才展开的提示条；收起期间保留原文案。 */
@Composable
internal fun SerialNotice(text: String, danger: Boolean) {
    val palette = LocalDeskPalette.current
    var last by remember { mutableStateOf(text to danger) }
    if (text.isNotBlank()) SideEffect { last = text to danger }
    val (shown, red) = if (text.isNotBlank()) text to danger else last
    val color = if (red) palette.danger else palette.approval
    SpringReveal(text.isNotBlank(), Modifier.fillMaxWidth()) {
        Text(shown, Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(9.dp)).background(color.copy(alpha = .12f))
            .padding(horizontal = 10.dp, vertical = 6.dp), color = color, fontSize = DeskType.caption)
    }
}

@Composable
private fun SerialDeviceBar(usb: UsbDevices, entries: List<SerialEntry>, entry: SerialEntry, session: SerialSession?) {
    val palette = LocalDeskPalette.current
    val busy by usb.busy.collectAsState()
    val current = session?.speed?.collectAsState()?.value
    val active = session?.active?.collectAsState()?.value == true
    val scope = rememberCoroutineScope()
    // 连接前也能选波特率；断开后保留上次使用的值。
    var baud by remember(entry.label) { mutableIntStateOf(current ?: WorkbenchPreferences.baud) }
    LaunchedEffect(current) { if (current != null) baud = current }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SlideRow(Modifier.weight(1f)) {
            SerialPicker(usb, entries, entry)
            if (entry.online) TaskPick("", (speeds + baud).distinct().sorted().map { it to "$it bps" }, baud, enabled = !active) {
                if (session != null) session.changeSpeed(scope, it) else baud = it
            }
        }
        if (!entry.online) TaskAction("移除记录", palette.textSecondary) { usb.links.value -= entry.label }
        else TaskAction(if (session == null) "连接" else "断开", if (session == null) palette.accent else palette.textSecondary, enabled = entry.key !in busy) {
            if (session != null) usb.disconnect(entry.key)
            else usb.devices.value.find { it.key == entry.key }?.let { usb.connect(it, baud) }
        }
    }
}

@Composable
private fun SerialPicker(usb: UsbDevices, entries: List<SerialEntry>, entry: SerialEntry) {
    val palette = LocalDeskPalette.current
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val several = entries.size > 1
    Row(BoundsReporter { anchor = it }.clip(RoundedCornerShape(9.dp)).background(if (several) palette.high else Color.Transparent)
        .clickable(several) { open = true }.height(34.dp).padding(horizontal = if (several) 11.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(7.dp).background(if (entry.connected) palette.accent else palette.textMuted, CircleShape))
        Text(entry.shortName(entries) + (if (entry.online) "" else " · 已拔出") + if (several) " ⌄" else "",
            color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(248.dp), alignEnd = false) {
        PopupCard {
            for (item in entries) PopupOption(item.label, if (item.connected) "已连接" else if (item.online) "未连接" else "已拔出，仅可查看记录", item.key == entry.key) {
                open = false
                usb.chosen.value = SerialChoice(item.key, item.label)
            }
        }
    }
}
