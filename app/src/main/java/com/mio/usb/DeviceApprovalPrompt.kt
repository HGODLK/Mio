package com.mio.usb

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.state.permission.PermissionKind
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskModalDialog

/** 设备请求的授权面板。选择先记下，等退场动画结束再应答，避免面板内容提前消失。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeviceApprovalPrompt(approvals: DeviceApprovals, request: DeviceRequest, openSettings: () -> Unit) {
    val palette = LocalDeskPalette.current
    var answer by remember(request) { mutableStateOf<(() -> Unit)?>(null) }
    var trust by remember(request) { mutableStateOf(false) }
    DeskModalDialog({ answer?.invoke() ?: approvals.deny(request) }, Modifier.widthIn(max = 460.dp).fillMaxWidth(.94f)) { close ->
        fun finish(action: () -> Unit) { answer = action; close() }
        Text("允许容器访问设备？", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        Text(request.kind.title + "\n" + request.label, color = palette.textPrimary, fontSize = DeskType.body)
        Text(request.kind.note + "。请核对正在运行的命令。", color = palette.textSecondary, fontSize = DeskType.detail)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(trust, { trust = it })
            Text(when {
                request.identity.exact -> "记住并信任此设备"
                request.kind == PermissionKind.BLUETOOTH -> "记住并信任此设备"
                else -> "记住并信任此型号（设备没有序列号，同型号都会放行）"
            }, color = palette.textSecondary, fontSize = DeskType.detail)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(openSettings) { Text("权限设置") }
            TextButton({ finish { approvals.deny(request) } }) { Text("拒绝") }
            TextButton({ finish { approvals.allow(request, forSession = true, trust = trust) } }) { Text("本会话无需询问") }
            TextButton({ finish { approvals.allow(request, trust = trust) } }) { Text("允许一次") }
        }
    }
}
