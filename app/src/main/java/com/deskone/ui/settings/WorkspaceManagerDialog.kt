package com.deskone.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.data.workspace.SyncStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/** 普通实色工作区管理弹窗：新增/切换/重命名/移除记录、同步工作副本与冲突处理。 */
@Composable
fun WorkspaceManagerDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val projects by graph.threads.projects.collectAsState()
    val selectedId by graph.threads.selectedProjectId.collectAsState()
    val syncStates by graph.workspaceManager.syncStates.collectAsState()
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            graph.workspaceManager.addExternal(uri, "外部工作区 ${projects.size}")
            onDismiss()
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.38f)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(0.88f).heightIn(max = 680.dp).clickable { },
                shape = RoundedCornerShape(20.dp), color = palette.container, border = BorderStroke(1.dp, palette.strong.copy(alpha = 0.55f)), shadowElevation = 18.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("工作区管理", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                            Text("外部目录通过系统文件选择器授权；运行时在真实工作副本上执行，同步不会上传文件到网络。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
                        }
                        SettingsChoice("打开已有目录", true, { picker.launch(null) })
                    }
                    Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        projects.forEach { project ->
                            val selected = project.id == selectedId
                            val sync = syncStates[project.id]
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (selected) palette.high else palette.low)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(project.name, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${project.storageKind.label} · ${project.locationLabel}", color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) {
                                            Text("运行时工作副本：${project.guestPath.orEmpty()}（Agent、终端、编辑器与文档共用）", color = palette.textMuted, fontSize = DeskType.micro, fontFamily = MonoFamily, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (!selected) SettingsChoice("切换", false, { graph.threads.selectProject(project.id); onDismiss() })
                                    if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) SettingsChoice("同步", false, { graph.workspaceManager.sync(project) })
                                    SettingsChoice("重命名", false, { renameId = project.id; renameValue = project.name })
                                    if (project.storageKind != WorkspaceStorageKind.DEFAULT) {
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
                            "移除记录不会删除用户原目录或其中文件；未同步的工作副本会保留在运行时目录，避免误删。外接设备离线或授权撤销时不会推断文件删除；TF 卡/U 盘/移动硬盘请通过“打开已有目录”授权。",
                            color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        SettingsChoice("关闭", false, onDismiss)
                    }
                }
            }
        }
    }
}
