package com.mio.ui.code

import com.mio.ui.fileDrag
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.WorkspaceUiState
import com.mio.data.workspace.OfficeFileKind
import com.mio.data.workspace.OfficeFileTypes
import com.mio.motion.deskTween
import com.mio.state.WorkbenchTab
import com.mio.theme.*
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.*
import com.mio.ui.quote.quotePath
import com.mio.ui.storage.DeviceWorkspaceFlow

@Composable
internal fun Explorer(graph: AppGraph, state: WorkspaceUiState, onOperation: (FileOp, String) -> Unit,
                      onDelete: (String) -> Unit, onImport: () -> Unit) {
    val palette = LocalDeskPalette.current
    val dirs = state.directoryChildren
    val snapshot = remember(graph.workspace, state.projectId, state.rootPath) {
        ExplorerSnapshot.last[graph.workspace]?.takeIf { it.project == state.projectId && it.root == state.rootPath }
            ?: ExplorerSnapshot(state.projectId, state.rootPath, emptySet(), null, 0, 0)
    }
    var open by remember(snapshot) { mutableStateOf(snapshot.openPaths) }
    var cursor by remember { mutableStateOf(state.selectedPath) }
    var menu by remember { mutableStateOf<Rect?>(null) }
    var deviceWorkspaceOpen by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    // 多选引用：按点选顺序插入。
    var picked by remember(snapshot) { mutableStateOf<List<String>?>(null) }
    val quoting = com.mio.ui.LocalQuoteDrag.current
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState(snapshot.firstIndex, snapshot.firstOffset)
    val selected = rememberUpdatedState(state.selectedPath)
    DisposableEffect(snapshot) {
        onDispose {
            ExplorerSnapshot.last[graph.workspace] = snapshot.apply {
                openPaths = open
                selectedPath = selected.value
                firstIndex = list.firstVisibleItemIndex
                firstOffset = list.firstVisibleItemScrollOffset
            }
        }
    }
    val hidden = com.mio.state.Preference.Hidden.enabled
    val ignoreBuild = com.mio.state.Preference.IgnoreBuild.enabled
    val compact = com.mio.state.Preference.Compact.enabled
    val filtered by androidx.compose.runtime.key(state.projectId) {
        produceState(snapshot.read(dirs, hidden, ignoreBuild).orEmpty(), dirs, hidden, ignoreBuild) {
            snapshot.read(dirs, hidden, ignoreBuild)?.let { value = it; return@produceState }
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                if (hidden && !ignoreBuild) dirs else dirs.mapValues { (_, items) ->
                    items.filter { file ->
                        val name = file.relativePath.substringAfterLast('/')
                        (hidden || (!name.startsWith(".") && !com.mio.data.workspace.OfficeFileTypes.isLockFile(name))) &&
                            (!ignoreBuild || !file.isDirectory || name !in setOf("build", "node_modules", "target", ".gradle"))
                    }
                }
            }
            snapshot.store(dirs, hidden, ignoreBuild, value)
        }
    }
    val rows = remember(open, filtered, compact) { explorerRows(filtered, open, compact) }
    val current = rows.find { it.path == cursor }
    val changes = state.git.files
    val status by produceState(emptyMap<String, String>(), changes) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            buildMap<String, String> {
                changes.forEach { file ->
                    put(file.path, file.status.toString())
                    var dir = file.path.substringBeforeLast('/', "")
                    while (dir.isNotEmpty()) {
                        put(dir, "●")
                        dir = dir.substringBeforeLast('/', "")
                    }
                }
            }
        }
    }
    LaunchedEffect(state.selectedPath) {
        cursor = state.selectedPath
        var parent = state.selectedPath?.substringBeforeLast('/', "").orEmpty()
        while (parent.isNotEmpty()) {
            open = open + parent
            parent = parent.substringBeforeLast('/', "")
        }
    }
    LaunchedEffect(open, state.treeVersion) { open.forEach(graph.workspace::loadDirectory) }
    var revealed by remember(snapshot) { mutableStateOf(snapshot.selectedPath) }
    LaunchedEffect(rows, cursor) {
        if (cursor == null) revealed = null
        val index = rows.indexOfFirst { it.path == cursor }
        if (index < 0 && cursor != null && cursor in open) {
            val chain = rows.firstOrNull { it.path.startsWith(cursor.orEmpty() + "/") }
            if (chain != null) {
                cursor = chain.path
                if (chain.folder && chain.path !in open) open = open + chain.path
            }
        }
        if (index >= 0 && cursor != revealed) {
            revealed = cursor
            if (list.layoutInfo.visibleItemsInfo.none { it.key == cursor }) list.scrollToItem(index)
        }
    }
    fun payload(paths: List<String>) = com.mio.ui.quote.QuotePayload(paths.mapNotNull { path ->
        graph.workspace.quotePath(path, dirs.values.any { files -> files.any { it.relativePath == path && it.isDirectory } })
    }).takeIf { it.items.isNotEmpty() }
    fun activate(row: ExplorerRow) {
        picked?.let { list -> if (!row.folder) { picked = if (row.path in list) list - row.path else list + row.path; return } }
        cursor = row.path
        if (!row.folder) {
            // 图片与音视频走文档工作台端内预览，其余文件仍进入代码编辑器。
            val kind = OfficeFileTypes.kindOf(row.path)
            if (kind == OfficeFileKind.IMAGE || kind == OfficeFileKind.AUDIO || kind == OfficeFileKind.VIDEO || kind == OfficeFileKind.PDF || OfficeFileTypes.isOffice(row.path)) {
                com.mio.ui.chat.openWorkspaceFile(graph, row.path, fromBrowser = true)
            } else {
                graph.workspace.openFile(row.path)
            }
        } else if (row.path in open) open = open - row.path
        else {
            open = open + row.path
            graph.workspace.loadDirectory(row.path)
        }
    }
    fun action(name: String) {
        menu = null
        val path = current?.path
        val dir = if (current?.folder == true) path.orEmpty() else path?.substringBeforeLast('/', "").orEmpty()
        when (name) {
            "引用到对话" -> path?.let { quoting?.send(payload(listOf(it))) }
            "多选引用" -> picked = listOfNotNull(path)
            "导入文件" -> onImport()
            "设备文件" -> deviceWorkspaceOpen = true
            "删除" -> path?.let(onDelete)
            "新建文件", "新建文件夹" -> {
                if (dir.isNotEmpty()) open = open + dir
                onOperation(FileOp(name, dir), "")
            }
            else -> if (path != null) onOperation(FileOp(name, path), when (name) {
                "重命名" -> path.substringAfterLast('/')
                "复制到（相对路径）" -> "$path.copy"
                else -> path
            })
        }
    }
    Column(Modifier.fillMaxSize().background(palette.low.copy(alpha = .32f))) {
        Row(Modifier.fillMaxWidth().height(32.dp).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().clickable { deviceWorkspaceOpen = true },
                verticalAlignment = Alignment.CenterVertically) {
                Text(state.projectName, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold, color = palette.textPrimary, fontSize = DeskType.caption)
                Icon(Icons.Rounded.KeyboardArrowDown, "切换浏览目录", Modifier.size(16.dp), tint = palette.textMuted)
            }
            DeskIconButton(Icons.Rounded.NoteAdd, "新建文件", { action("新建文件") }, size = 25.dp, iconSize = 15.dp)
            DeskIconButton(Icons.Rounded.CreateNewFolder, "新建文件夹", { action("新建文件夹") }, size = 25.dp, iconSize = 15.dp)
            DeskIconButton(Icons.Rounded.Refresh, "刷新文件树", { graph.workspace.refresh() }, size = 25.dp, iconSize = 15.dp)
            DeskIconButton(Icons.Rounded.UnfoldLess, "全部折叠", { open = emptySet(); cursor = null }, size = 25.dp, iconSize = 15.dp)
            Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
                DeskIconButton(Icons.Rounded.MoreHoriz, "文件操作", { menu = anchor }, size = 25.dp, iconSize = 15.dp)
            }
        }
        if (graph.workspace.currentProject()?.browserOnly == true) {
            Text("‹ 返回当前工作区", color = palette.accent, fontSize = DeskType.caption,
                modifier = Modifier.fillMaxWidth().clickable { graph.fileBrowser.follow() }.padding(8.dp))
        }
        AnchoredPopup(menu != null, { menu = null }, anchorBounds = menu ?: anchor, alignEnd = false, modifier = Modifier.width(222.dp)) {
            PopupCard {
                val options = listOf("新建文件", "新建文件夹", "导入文件", "设备文件") + if (current == null) emptyList()
                    else listOf("引用到对话", "多选引用", "重命名", "复制到（相对路径）", "移动到（相对路径）", "删除")
                options.forEach { name -> PopupOption(name, null, false) { action(name) } }
            }
        }
        if (rows.isEmpty() && "" in filtered) Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (state.loading) "加载中…" else state.treeError ?: "空文件夹",
                color = if (state.treeError == null) palette.textMuted else palette.danger, fontSize = DeskType.caption)
            if (state.treeError != null) {
                DeskPill("重试", color = palette.accent, background = palette.accentSoft,
                    onClick = { graph.workspace.refresh() })
            }
        }
        ExplorerList(rows, open, cursor, Modifier.fillMaxWidth().weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || rows.isEmpty() || event.isCtrlPressed || event.isAltPressed) return@onPreviewKeyEvent false
            val index = rows.indexOf(current)
            when (event.key) {
                Key.DirectionDown -> cursor = rows[(index + 1).coerceAtMost(rows.lastIndex)].path
                Key.DirectionUp -> cursor = rows[(index - 1).coerceAtLeast(0)].path
                Key.DirectionLeft -> if (cursor in open) open = open - cursor.orEmpty() else current?.parent?.takeIf { it.isNotBlank() }?.let { cursor = it }
                Key.DirectionRight -> if (current?.folder == true) {
                    if (current.path !in open) activate(current)
                    else rows.getOrNull(index + 1)?.takeIf { it.parent == current.path }?.let { cursor = it.path }
                }
                Key.Enter -> current?.let(::activate)
                Key.F2 -> action("重命名")
                Key.Delete -> action("删除")
                Key.F5 -> graph.workspace.refresh()
                else -> return@onPreviewKeyEvent false
            }
            true
        }.focusable(), list = list, status = status, dirty = state.dirtyPaths, picked = picked,
            quote = { row -> payload(picked?.takeIf { row.path in it } ?: listOf(row.path)) },
            menu = { row, bounds -> cursor = row.path; menu = bounds },
            activate = { row -> focus.requestFocus(); activate(row) })
        com.mio.ui.settings.SettingsReveal(picked != null) {
            Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                com.mio.ui.QuoteHandle("引用 ${picked?.size ?: 0} 项") { payload(picked.orEmpty()).also { if (it != null) picked = null } }
                com.mio.ui.task.TaskAction("取消", palette.textSecondary) { picked = null }
            }
        }
    }
    if (deviceWorkspaceOpen) {
        DeviceWorkspaceFlow(graph = graph, onClose = { deviceWorkspaceOpen = false },
            onBrowse = { path ->
                graph.fileBrowser.browse(path)
                deviceWorkspaceOpen = false
            })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ExplorerItem(row: ExplorerRow, selected: Boolean, expanded: Boolean, status: String?, dirty: Boolean,
                         activate: () -> Unit, menu: (Rect) -> Unit, modifier: Modifier = Modifier,
                         quote: () -> com.mio.ui.quote.QuotePayload? = { null }) {
    val p = LocalDeskPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val latest by rememberUpdatedState(menu)
    val indent = (row.depth * 13).coerceAtMost(91)
    val angle by animateFloatAsState(if (expanded) 90f else 0f, deskTween(145), label = "目录箭头")
    // 选中/悬停背景只在已有行上渐变，保持行高不变，避免打断连续展开操作。
    val background by animateColorAsState(
        when { selected -> p.accentSoft; hovered -> p.high; else -> Color.Transparent },
        deskTween(if (selected || hovered) 130 else 0), label = "文件树选中背景")
    val marker = animateFloatAsState(if (selected) 1f else 0f, deskTween(130), label = "文件树选中标记")
    Row(modifier.fillMaxWidth().height(27.dp).onGloballyPositioned { bounds = it.boundsInWindow() }
        .background(background)
        .drawBehind {
            for (i in 0 until minOf(row.depth, 7)) {
                val x = (11 + i * 13).dp.toPx()
                drawLine(p.strong.copy(alpha = 0.45f), Offset(x, 0f), Offset(x, size.height))
            }
            if (selected && marker.value > 0f) drawLine(p.accent.copy(alpha = marker.value), Offset.Zero, Offset(0f, size.height), 4.dp.toPx())
        }.hoverable(source).pointerHoverIcon(PointerIcon.Hand)
        .pointerInput(row.path) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                        event.changes.forEach { it.consume() }
                        latest(bounds)
                    }
                }
            }
        }.then(Modifier.fileDrag(row.path, indent + 12, quote) { latest(bounds) }
            .combinedClickable(interactionSource = source, indication = null, onClick = activate))
        .padding(start = (4 + indent).dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (row.folder) {
            Icon(Icons.Rounded.KeyboardArrowRight, if (expanded) "折叠" else "展开",
                Modifier.size(16.dp).graphicsLayer { rotationZ = angle }, tint = p.textSecondary)
        }
        com.mio.ui.components.FileSymbol(row.path, 16.dp, row.folder)
        Text(row.label, Modifier.weight(1f).padding(start = 4.dp), color = if (status != null) p.approval else p.textPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = DeskType.caption)
        if (dirty || status != null) Text(if (dirty) "●" else status.orEmpty(), color = p.approval, fontSize = DeskType.micro)
    }
}
