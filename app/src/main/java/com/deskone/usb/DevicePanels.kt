package com.deskone.usb

import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.deskone.theme.*
import com.deskone.ui.chat.copyToClipboard

@Composable
private fun Hint(text: String) {
    if (text.isNotBlank()) Text(text,color=LocalDeskPalette.current.textSecondary,fontSize=DeskType.detail)
}

@Composable
private fun Command(text: String) {
    val context = LocalContext.current
    Row(verticalAlignment=Alignment.CenterVertically) {
        SelectionContainer(Modifier.weight(1f)) {
            Text(text, fontFamily=MonoFamily, fontSize=DeskType.caption,color=LocalDeskPalette.current.textPrimary)
        }
        TextButton({ copyToClipboard(context,text) }) { Text("复制") }
    }
}

@Composable
internal fun UsbPanel(usb: UsbDevices) {
    val list by usb.raw.usb.collectAsState()
    val error by usb.raw.error.collectAsState()
    val sessions by usb.sessions.collectAsState()
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text("USB 接口 · "+list.size,Modifier.weight(1f),color=LocalDeskPalette.current.textPrimary)
        TextButton(usb::refresh) { Text("刷新") }
    }
    Hint(error)
    if (list.isEmpty()) Hint("未发现 USB 设备，请检查数据线和 OTG。")
    list.forEach { entry ->
        key(entry.id) {
            var detail by remember { mutableStateOf(false) }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { detail = !detail }) {
                    Text(entry.label,color=LocalDeskPalette.current.textPrimary)
                    Hint("#"+entry.id+"  "+entry.kinds.joinToString(" · "))
                }
                if (!entry.allowed) TextButton({ usb.raw.authorize(entry) }) { Text("授权") }
                else TextButton({ detail = !detail }) { Text(if (detail) "收起" else "详情") }
            }
            if (detail) {
                SelectionContainer { Hint(entry.info().getJSONArray("interfaces").toString(2)) }
            }
            if (entry.allowed) {
                val tool = when {
                    "ADB" in entry.kinds -> "adb devices"
                    "Fastboot" in entry.kinds -> "fastboot devices"
                    "DFU" in entry.kinds -> "dfu-util -l"
                    else -> "lsusb"
                }
                Command("desk-device usb "+entry.id+" "+tool)
                if (sessions.keys.any { it.startsWith(entry.id+"-") }) Hint("串口正在使用。访问同一接口前请先断开串口。")
            }
            HorizontalDivider(color=LocalDeskPalette.current.subtle)
        }
    }
}

@Composable
private fun PermissionGate(permissions: List<String>,content: @Composable () -> Unit) {
    val context = LocalContext.current
    fun allowed() = permissions.all { context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }
    var granted by remember(permissions) { mutableStateOf(allowed()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted=allowed() }
    if (granted) content() else {
        Hint("发现并连接附近设备需要系统授权。")
        TextButton({ launcher.launch(permissions.toTypedArray()) }) { Text("允许访问") }
    }
}

@Composable
internal fun NetworkPanel(lan: LocalDevices) {
    PermissionGate(if (Build.VERSION.SDK_INT>=37) listOf("android.permission.ACCESS_LOCAL_NETWORK") else emptyList()) {
        val services by lan.services.collectAsState()
        val status by lan.status.collectAsState()
        val busy by lan.busy.collectAsState()
        var address by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        DisposableEffect(lan) { lan.discover(); onDispose { lan.stop() } }
        Text("无线 ADB",color=LocalDeskPalette.current.textPrimary)
        Hint("首次配对填配对端口和六位码，配对后用无线调试主页上的端口连接。")
        OutlinedTextField(address,{ address=it.trim() },Modifier.fillMaxWidth(),singleLine=true,label={Text("IP 或主机名:端口")})
        OutlinedTextField(pin,{ pin=it.filter(Char::isDigit).take(6) },Modifier.fillMaxWidth(),singleLine=true,
            label={Text("配对码 · 仅首次需要")},visualTransformation=PasswordVisualTransformation())
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            listOf("pair" to "配对","connect" to "连接","disconnect" to "断开","devices" to "列表").forEach { (op,name) ->
                TextButton({ lan.adb(op,address,pin); pin="" }, enabled=!busy,contentPadding=PaddingValues(0.dp)) { Text(name) }
            }
        }
        SelectionContainer { Hint(status) }
        HorizontalDivider(color=LocalDeskPalette.current.subtle)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("发现的服务",Modifier.weight(1f),color=LocalDeskPalette.current.textPrimary)
            TextButton(lan::discover) { Text("刷新") }
        }
        services.forEach { service ->
            val adb = service.kind.startsWith("adb-")
            Hint(service.title+" · "+service.kind)
            if (adb) TextButton({ address=service.endpoint }) { Text("填入 "+service.endpoint) }
            else Command(service.endpoint)
        }
    }
}

@Composable
internal fun BluetoothPanel(radio: BluetoothLink) {
    val permissions = if (Build.VERSION.SDK_INT>=31) listOf("android.permission.BLUETOOTH_SCAN","android.permission.BLUETOOTH_CONNECT")
        else listOf("android.permission.ACCESS_FINE_LOCATION")
    PermissionGate(permissions) {
        val peers by radio.peers.collectAsState()
        val connected by radio.connected.collectAsState()
        val status by radio.message.collectAsState()
        val attributes by radio.attributes.collectAsState()
        DisposableEffect(radio) { onDispose { radio.stopScan() } }
        if (connected.isEmpty()) {
            TextButton(radio::scan) { Text("扫描附近设备") }
        } else {
            Text(connected,color=LocalDeskPalette.current.textPrimary)
            TextButton(radio::disconnect) { Text("断开连接") }
        }
        Hint(status)
        Command("desk-device ble list")
        if (connected.isNotEmpty()) {
            attributes.groupBy { it.service.uuid }.forEach { (uuid,chars) ->
                Hint("服务 $uuid")
                chars.forEach { c ->
                    val props = listOf(2 to "read",4 to "write",8 to "write",16 to "notify",32 to "notify")
                        .filter { c.properties and it.first != 0 }.map { it.second }.distinct()
                    Hint(props.joinToString(" · "))
                    props.forEach { op ->
                        Command("desk-device ble "+op+" "+c.uuid+if (op=="write") " HEX" else "")
                    }
                }
            }
        } else peers.values.forEach { p ->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name,color=LocalDeskPalette.current.textPrimary,maxLines=1)
                    Hint(p.device.address + (p.rssi?.let { " · $it dBm" } ?: " · 已配对"))
                }
                TextButton({ radio.connect(p,false) }) { Text("BLE") }
                TextButton({ radio.connect(p,true) }) { Text("SPP") }
            }
        }
    }
}
