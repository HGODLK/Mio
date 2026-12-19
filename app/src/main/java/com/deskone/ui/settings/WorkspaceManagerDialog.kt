package com.deskone.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.data.workspace.SyncStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskModalDialog
import com.deskone.ui.storage.DeviceWorkspaceFlow

/**
 * 普通实色工作区管理弹窗：新建工作区、打开设备文件夹、通过系统选择文件夹（SAF）三入口；
 * 并支持切换、重命名、移除记录、同步工作副本与冲突处理。设备存储授权状态由控制器持有，未授权先显示说明。
 */
@Composable
fun WorkspaceManagerDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val projects by graph.threads.projects.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val selectedId by graph.threads.selectedProjectId.collectAsState()
    val syncStates by graph.workspaceManager.syncStates.collectAsState()
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deviceWorkspaceOpen by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            graph.workspaceManager.addExternal(uri, "外部工作区 ${projects.size}")
            onDismiss()
        }
    }
    if (deviceWorkspaceOpen) {
        // 同一时间只保留一个模态弹窗：设备授权说明或目录选择器覆盖在管理弹窗之上；绑定完成后关闭管理弹窗。
        DeviceWorkspaceFlow(
            graph = graph,
            onClose = { deviceWorkspaceOpen = false },
            onBound = {
                deviceWorkspaceOpen = false
                onDismiss()
            },
        )
    } else {
        DeskModalDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(0.88f).heightIn(max = 680.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { close ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("工作区管理", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                // 入口一：新建工作区（保留原有新建表单）。
                LocalWorkspaceForm(graph) {
                    graph.threads.selectProject(it.id)
                    onDismiss()
                }
                // 入口二、三：打开设备文件夹 / 通过系统选择文件夹（保留原有 SAF 方案）。
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SettingsChoice("打开设备文件夹", false, { deviceWorkspaceOpen = true }, Modifier.weight(1f))
                    SettingsChoice("通过系统选择文件夹", true, { picker.launch(null) }, Modifier.weight(1f))
                }
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    projects.forEach { project ->
                        val selected = project.id == selectedId
                        val count = threads.count { it.projectId == project.id && !it.archived && !it.isDraft }
                        val sync = syncStates[project.id]
                        val deviceSource = graph.workspaceManager.deviceSourcePath(project)
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (selected) palette.high else palette.low)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(project.name, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$count 个对话 · ${project.storageKind.label} · ${project.locationLabel}", color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) {
                                        val sourceNote = if (deviceSource != null) {
                                            "设备源目录：$deviceSource（仅同步所选目录；Agent 只操作工作副本）"
                                        } else {
                                            "运行时工作副本：${project.guestPath.orEmpty()}（Agent、终端、编辑器与文档共用）"
                                        }
                                        Text(sourceNote, color = palette.textMuted, fontSize = DeskType.micro, fontFamily = MonoFamily, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (!selected) SettingsChoice("切换", false, { graph.threads.selectProject(project.id); onDismiss() })
                                if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) SettingsChoice("同步", false, { graph.workspaceManager.sync(project) })
                                SettingsChoice("重命名", false, { renameId = project.id; renameValue = project.name })
                                if (project.storageKind != WorkspaceStorageKind.DEFAULT && count == 0) {
                                    SettingsChoice("移除记录", false, { graph.workspaceManager.remove(project.id) })
                                }
                            }
                            if (renameId == project.id) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SettingsField("显示名称", renameValue, { renameValue = it }, Modifier.weight(1f))
                                    SettingsChoice("保存", true, {
                                        if (renameValue.isNotBlank()) graph.workspaceManager.rename(project.id, renameValue)
                                        renameId = null
                                    })
                                    SettingsChoice("取消", false, { renameId = null })
                                }
                            }
                            sync?.let { state ->
                                val statusText = when (state.status) {
                                    SyncStatus.IDLE -> "尚未同步"
                                    SyncStatus.SYNCING -> "同步中 ${state.processed}/${state.total}（拉取 ${state.pulled}，写回 ${state.pushed}）"
                                    SyncStatus.SYNCED -> "已同步，拉取 ${state.pulled}，写回 ${state.pushed}"
                                    SyncStatus.OFFLINE -> "离线"
                                    SyncStatus.ERROR -> "同步失败"
                                    SyncStatus.CONFLICT -> "存在冲突 ${state.conflicts.size}"
                                    SyncStatus.READ_ONLY -> "源目录只读"
                                }
                                val tone = when (state.status) {
                                    SyncStatus.ERROR, SyncStatus.OFFLINE -> palette.danger
                                    SyncStatus.CONFLICT, SyncStatus.READ_ONLY -> palette.approval
                                    SyncStatus.SYNCED -> palette.cdp
                                    else -> palette.textMuted
                                }
                                Text(statusText, color = tone, fontSize = DeskType.caption)
                                if (state.total > 0 && state.status == SyncStatus.SYNCING) {
                                    val fraction = (state.processed.toFloat() / state.total).coerceIn(0f, 1f)
                                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                                        Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(palette.accent))
                                    }
                                }
                                state.message?.takeIf { it.isNotBlank() && it != "已同步" }?.let {
                                    Text(it, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp)
                                }
                                state.conflicts.forEach { path ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(path, color = palette.textPrimary, fontSize = DeskType.caption, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        SettingsChoice("用外部版本", false, { graph.workspaceManager.resolveConflict(project, path, keepSource = true) })
                                        SettingsChoice("用工作副本", false, { graph.workspaceManager.resolveConflict(project, path, keepSource = false) })
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        "归档或移走全部对话后可移除记录，文件会保留；设备目录和系统目录只通过工作副本同步，不会静默覆盖原文件。",
                        color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SettingsChoice("关闭", false, close)
                }
            }
        }
    }
}