package com.mio.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import com.mio.motion.deskTween
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.mio.AppGraph
import com.mio.core.model.Project
import com.mio.core.model.WorkspaceStorageKind
import com.mio.data.workspace.SyncStatus
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily

/**
 * 工作区管理内容：新建未命名工作区（可直接跳过改名）、打开设备文件夹、通过系统选择文件夹（自动取名）、
 * 切换/重命名/移除记录、外部工作副本同步与冲突处理。侧栏内部页直接嵌入，无弹窗。
 */
@Composable
internal fun WorkspaceManagerPanel(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    onBind: (() -> Unit)? = null,
    onOpenDevicePicker: (() -> Unit)? = null,
    onSystemPick: (() -> Unit)? = null,
    onWorkspaceSelected: (() -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    val projects by graph.threads.projects.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val memory = remember(context) { com.mio.ui.sidebar.WorkspaceSidebarMemoryStore.get(context) }
    val pins by memory.pinnedIds.collectAsState()
    val manual by memory.manualOrder.collectAsState()
    val recent by memory.recentIds.collectAsState()
    val ordered = com.mio.ui.sidebar.orderSidebarWorkspaces(projects, pins, manual + recent)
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

    var adding by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<String?>(null) }
    val counts = remember(threads) {
        threads.asSequence().filterNot { it.archived || it.isDraft }.groupingBy { it.projectId }.eachCount()
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item("add") {
            SettingsChoice(if (adding) "收起" else "＋ 添加工作区", adding, { adding = !adding }, Modifier.fillMaxWidth())
            androidx.compose.animation.AnimatedVisibility(adding) {
                Column {
                    SettingsRow("新建空白工作区", onClick = { adding = false; createUnnamed() })
                    onOpenDevicePicker?.let { SettingsRow("打开设备文件夹", onClick = it) }
                    onSystemPick?.let { SettingsRow("通过系统选择文件夹", onClick = it) }
                }
            }
            createError?.let { Text(it, color = palette.approval, fontSize = DeskType.caption) }
        }
        onBind?.let { bind -> item("binding") { SettingsRow("当前会话的工作区", onClick = bind) } }
        ordered.forEach { project ->
            val expanded = details == project.id || renameId == project.id
            item(project.id) {
                WorkspaceManagerCard(
                    expanded = expanded,
                    extraActions = {
                        val pinned = project.id in pins
                        val group = ordered.filter { (it.id in pins) == pinned }.map { it.id }
                        val index = group.indexOf(project.id)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SettingsChoice(if (pinned) "取消置顶" else "置顶", pinned, { memory.togglePinned(project.id) }, Modifier.weight(1f))
                            SettingsChoice("上移", false, { memory.move(group, index, -1, pinned) }, Modifier.weight(1f), index > 0)
                            SettingsChoice("下移", false, { memory.move(group, index, 1, pinned) }, Modifier.weight(1f), index < group.lastIndex)
                        }
                        val conflicts = syncStates[project.id]?.conflicts.orEmpty()
                        if (conflicts.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 240.dp)) {
                            items(conflicts, key = { it }) { path ->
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
                    },
                    toggle = {
                        details = if (expanded) null else project.id
                        renameId = null
                    },
                    graph = graph,
                    project = project,
                    selected = project.id == selectedId,
                    count = counts[project.id] ?: 0,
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
        }
    }
}

@Composable
private fun WorkspaceManagerCard(
    expanded: Boolean,
    extraActions: @Composable () -> Unit,
    toggle: () -> Unit,
    graph: AppGraph,
    project: Project,
    selected: Boolean,
    count: Int,
    sync: com.mio.data.workspace.WorkspaceSyncState?,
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
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.accentSoft else palette.low).padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onSelect,
            ).padding(4.dp)) {
                Text(project.name, color = palette.textPrimary, fontWeight = FontWeight.Medium,
                    fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(project.locationLabel, color = palette.textMuted, fontSize = DeskType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val note = when (sync?.status) {
                    SyncStatus.ERROR -> " · 同步失败"
                    SyncStatus.CONFLICT -> " · 有冲突"
                    SyncStatus.SYNCING -> " · 同步中"
                    SyncStatus.OFFLINE -> " · 离线"
                    SyncStatus.SYNCED -> if (sync.total == 0) " · 未发现文件" else ""
                    else -> ""
                }
                Text((if (selected) "当前 · " else "") + "$count 个对话$note", color = palette.textSecondary, fontSize = DeskType.caption)
            }
            SettingsChoice(if (expanded) "收起" else "更多", false, toggle)
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(deskTween(250), expandFrom = Alignment.Top),
            exit = shrinkVertically(deskTween(250), shrinkTowards = Alignment.Top),
        ) {
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (project.storageKind == WorkspaceStorageKind.DEVICE_DIRECT) SettingsCaption("直连设备目录，修改直接写入原文件。")
                if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) {
                    Text("工作副本 " + project.guestPath.orEmpty(), color = palette.textMuted, fontSize = DeskType.micro)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) {
                        SettingsChoice("同步", false, { graph.workspaceManager.sync(project) }, Modifier.weight(1f))
                    }
                    SettingsChoice("重命名", false, onStartRename, Modifier.weight(1f))
                }
                if (project.storageKind != WorkspaceStorageKind.DEFAULT) {
                    WorkspaceDeleteAction(graph, project, removable)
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
                }
                extraActions()
            }
        }
    }
}
