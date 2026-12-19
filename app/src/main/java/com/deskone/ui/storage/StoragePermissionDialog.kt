package com.deskone.ui.storage

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deskone.AppGraph
import com.deskone.data.storage.DeviceGrantRoute
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskModalDialog
import com.deskone.ui.settings.SettingsChoice

/**
 * 用户主动进入“设备文件/打开设备文件夹”且尚未授权时的权限说明。
 * 不自动跳转系统设置；点“前往授权”才发起：Android 11+ 打开所有文件访问权限页，Android 10 及以下请求运行时存储权限。
 * 返回应用后通过 ON_RESUME 重新查询授权状态并由上层流程切换到目录选择器。
 */
@Composable
internal fun StoragePermissionDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val access by graph.workspaceManager.deviceAccessState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var attempted by remember { mutableStateOf(false) }
    var returnedWithoutGrant by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                graph.workspaceManager.refreshDeviceAccess()
                if (attempted) returnedWithoutGrant = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        attempted = true
        graph.workspaceManager.refreshDeviceAccess()
        if (result.values.none { it }) returnedWithoutGrant = true
    }

    fun requestAccess() {
        actionError = null
        returnedWithoutGrant = false
        attempted = true
        when (access.route) {
            DeviceGrantRoute.RUNTIME_PERMISSIONS -> {
                if (access.runtimePermissions.isNotEmpty()) {
                    runtimeLauncher.launch(access.runtimePermissions.toTypedArray())
                } else {
                    actionError = "当前系统无法请求存储权限，请改用“通过系统选择文件夹”。"
                }
            }
            DeviceGrantRoute.ALL_FILES_ACCESS_SETTINGS -> {
                if (!graph.workspaceManager.openDeviceAccessSettings()) {
                    actionError = "无法打开系统授权页面，请在系统设置中为 DeskOne 开启“所有文件访问权限”，或改用“通过系统选择文件夹”。"
                }
            }
            DeviceGrantRoute.NONE -> Unit
        }
    }

    DeskModalDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(0.9f),
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) { close ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("访问设备文件", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
            Text(
                "允许 DeskOne 浏览和管理设备共享存储中的文件，\n并将选择的文件夹作为工作区使用。",
                color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 22.sp,
            )
            if (access.restrictedByScopedStorage) {
                Text(
                    "当前系统未启用旧版存储访问，文件路径方式可能无法浏览设备目录，建议改用“通过系统选择文件夹”。",
                    color = palette.approval, fontSize = DeskType.caption, lineHeight = 18.sp,
                )
            }
            actionError?.let { Text(it, color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp) }
            if (returnedWithoutGrant && !access.granted) {
                Text("尚未获得授权。可再次前往授权，或先使用“通过系统选择文件夹”。", color = palette.approval, fontSize = DeskType.caption, lineHeight = 18.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SettingsChoice("暂不", false, close)
                SettingsChoice("前往授权", true, ::requestAccess)
            }
        }
    }
}