package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.data.workspace.SyncStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/**
 * 工作区管理内容：新建未命名工作区（可直接跳过改名）、打开设备文件夹、通过系统选择文件夹（自动取名）、
 * 切换/重命名/移除记录、外部工作副本同步与冲突处理。侧栏内部页直接嵌入，无弹窗。
 */
@Composable
internal fun WorkspaceManagerPanel(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    onOpenDevicePicker: (() -> Unit)? = null,
    onSystemPick: (() -> Unit)? = null,
    onWorkspaceSelected: (() -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    val projects by graph.threads.projects.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val selectedId by graph.threads.selectedProjectId.collectAsState()
    val syncStates by graph.workspaceManager.syncStates.collectAsState()
    val engine by graph.engine.status.collectAsState()
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }

    fun createUnnamed() {
        if (!engine.ready) {
            createError = "运行环境就绪后即可创建本地工作区"
            return
        }
        createError = null
        createUnnamedLocalWorkspace(graph)
            .onSuccess { project ->
                graph.threads.selectProject(project.id)
                renameId = project.id
                renameValue = project.name
                onWorkspaceSelected?.invoke()
            }
            .onFailure { createError = it.message ?: "无法创建工作区" }
    }

    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(scrollState).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsChoice("新建未命名工作区", true, ::createUnnamed, modifier = Modifier.fillMaxWidth())
        Text(
            "新建后可直接改名或点“跳过”保留未命名名称。",
            color = palette.textMuted,
            fontSize = DeskType.caption,
        )
        if (onOpenDevicePicker != null) {
            SettingsChoice("打开设备文件夹", false, onOpenDevicePicker, modifier = Modifier.fillMaxWidth())
        }
        if (onSystemPick != null) {
            SettingsChoice("通过系统选择文件夹", false, onSystemPick, modifier = Modifier.fillMaxWidth())
        }
        Text(
            "打开设备目录或系统选择文件夹都会按所选目录名自动命名工作区，并只同步所选目录到工作副本；Agent 不会获得整个设备的文件权限。",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
        createError?.let { Text(it, color = palette.approval, fontSize = DeskType.caption, lineHeight = 18.sp) }

        projects.forEach { project ->
            WorkspaceManagerCard(
                graph = graph,
                project = project,
                selected = project.id == selectedId,
                count = threads.count { it.projectId == project.id && !it.archived && !it.isDraft },
                sync = syncStates[project.id],
                removable = canRemoveWorkspace(project, threads),
                renameActive = renameId == project.id,
                renameValue = renameValue,
                onRenameValue = { renameValue = it.take(WORKSPACE_NAME_MAX_LENGTH) },
                onStartRename = {
                    renameId = project.id
                    renameValue = project.name
                },
                onSaveRename = {
                    if (renameValue.isNotBlank()) graph.workspaceManager.rename(project.id, renameValue)
                    renameId = null
                },
                onSkipRename = { renameId = null },
                onSelect = {
                    graph.threads.selectProject(project.id)
                    onWorkspaceSelected?.invoke()
                },
            )
        }
        Text(
            "默认工作区不可移除；其他工作区需归档或移走全部对话后才能移除记录，文件会保留。设备目录和系统目录只通过工作副本同步，不会静默覆盖原文件。",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun WorkspaceManagerCard(
    graph: AppGraph,
    project: Project,
    selected: Boolean,
    count: Int,
    sync: com.deskone.data.workspace.WorkspaceSyncState?,
    removable: Boolean,
    renameActive: Boolean,
    renameValue: String,
    onRenameValue: (String) -> Unit,
    onStartRename: () -> Unit,
    onSaveRename: () -> Unit,
    onSkipRename: () -> Unit,
    onSelect: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val deviceSource = graph.workspaceManager.deviceSourcePath(project)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.high else palette.low)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        project.name,
                        color = palette.textPrimary,
                        fontSize = DeskType.body,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (selected) {
                        Text(
                            "当前",
                            color = palette.accent,
                            fontSize = DeskType.micro,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.accentSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    "$count 个对话 · ${project.storageKind.label} · ${project.locationLabel}",
                    color = palette.textSecondary,
                    fontSize = DeskType.caption,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) {
                    val sourceNote = if (deviceSource != null) {
                        "设备源目录：$deviceSource（仅同步所选目录；Agent 只操作工作副本）"
                    } else {
                        "运行时工作副本：${project.guestPath.orEmpty()}（Agent、终端、编辑器与文档共用）"
                    }
                    Text(
                        sourceNote,
                        color = palette.textMuted,
                        fontSize = DeskType.micro,
                        fontFamily = MonoFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!selected) SettingsChoice("切换", false, onSelect, Modifier.weight(1f))
            if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) {
                SettingsChoice("同步", false, { graph.workspaceManager.sync(project) }, Modifier.weight(1f))
            }
            SettingsChoice("重命名", false, onStartRename, Modifier.weight(1f))
        }
        if (project.storageKind != WorkspaceStorageKind.DEFAULT) {
            SettingsChoice(
                "移除记录",
                false,
                {
                    graph.workspaceManager.remove(project.id)
                    graph.shell.showToast("已移除工作区记录，原文件保留")
                },
                enabled = removable,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!removable) {
                Text(
                    "归档或移走全部对话后可移除记录",
                    color = palette.textMuted,
                    fontSize = DeskType.micro,
                    lineHeight = 16.sp,
                )
            }
        }
        if (renameActive) {
            SettingsField(
                label = "显示名称",
                value = renameValue,
                onValueChange = onRenameValue,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsChoice("跳过", false, onSkipRename, Modifier.weight(1f))
                SettingsChoice("保存", true, onSaveRename, Modifier.weight(1f))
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
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        path,
                        color = palette.textPrimary,
                        fontSize = DeskType.caption,
                        fontFamily = MonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingsChoice("用外部版本", false, { graph.workspaceManager.resolveConflict(project, path, keepSource = true) }, Modifier.weight(1f))
                        SettingsChoice("用工作副本", false, { graph.workspaceManager.resolveConflict(project, path, keepSource = false) }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
