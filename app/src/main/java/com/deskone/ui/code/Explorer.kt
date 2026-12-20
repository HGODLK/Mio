package com.deskone.ui.code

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
import com.deskone.AppGraph
import com.deskone.core.model.WorkspaceUiState
import com.deskone.data.workspace.OfficeFileKind
import com.deskone.data.workspace.OfficeFileTypes
import com.deskone.motion.deskTween
import com.deskone.state.WorkbenchTab
import com.deskone.theme.*
import com.deskone.ui.chat.PopupCard
import com.deskone.ui.chat.PopupOption
import com.deskone.ui.components.*
import com.deskone.ui.storage.DeviceWorkspaceFlow

@Composable
internal fun Explorer(graph: AppGraph, state: WorkspaceUiState, onOperation: (FileOp, String) -> Unit,
                      onDelete: (String) -> Unit, onImport: () -> Unit) {
    val palette = LocalDeskPalette.current
    val dirs = state.directoryChildren
    var open by remember { mutableStateOf(emptySet<String>()) }
    var cursor by remember { mutableStateOf(state.selectedPath) }
    var menu by remember { mutableStateOf<Rect?>(null) }
    var deviceWorkspaceOpen by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val rows = remember(open, dirs) { explorerRows(dirs, open) }
    val current = rows.find { it.path == cursor }
    val status = remember(state.git.files) {
        buildMap<String, String> {
            state.git.files.forEach { file ->
                put(file.path, file.status.toString())
                var dir = file.path.substringBeforeLast('/', "")
                while (dir.isNotEmpty()) {
                    put(dir, "●")
                    dir = dir.substringBeforeLast('/', "")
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
    LaunchedEffect(rows, cursor) {
        val index = rows.indexOfFirst { it.path == cursor }
        if (index < 0 && cursor != null && cursor in open) {
            val chain = rows.firstOrNull { it.path.startsWith(cursor.orEmpty() + "/") }
            if (chain != null) {
                cursor = chain.path
                if (chain.folder && chain.path !in open) open = open + chain.path
            }
        }
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    fun activate(row: ExplorerRow) {
        cursor = row.path
        if (!row.folder) {
            // 图片与音视频走文档工作台端内预览，其余文件仍进入代码编辑器。
            val kind = OfficeFileTypes.kindOf(row.path)
            if (kind == OfficeFileKind.IMAGE || kind == OfficeFileKind.AUDIO || kind == OfficeFileKind.VIDEO || kind == OfficeFileKind.PDF || OfficeFileTypes.isOffice(row.path)) {
                com.deskone.ui.chat.openWorkspaceFile(graph, row.path)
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
    Column(Modifier.fillMaxHeight().width(204.dp).background(palette.low)) {
        Row(Modifier.fillMaxWidth().height(32.dp).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.projectName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold, color = palette.textPrimary, fontSize = DeskType.caption)
            DeskIconButton(Icons.Rounded.NoteAdd, "新建文件", { action("新建文件") }, size = 25.dp, iconSize = 15.dp)
            DeskIconButton(Icons.Rounded.CreateNewFolder, "新建文件夹", { action("新建文件夹") }, size = 25.dp, iconSize = 15.dp)
            DeskIconButton(Icons.Rounded.Refresh, "刷新文件树", { graph.workspace.refresh() }, size = 25.dp, iconSize = 15.dp)
            DeskIconButton(Icons.Rounded.UnfoldLess, "全部折叠", { open = emptySet(); cursor = null }, size = 25.dp, iconSize = 15.dp)
            Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
                DeskIconButton(Icons.Rounded.MoreHoriz, "文件操作", { menu = anchor }, size = 25.dp, iconSize = 15.dp)
            }
        }
        AnchoredPopup(menu != null, { menu = null }, anchorBounds = menu ?: anchor, alignEnd = false, modifier = Modifier.width(222.dp)) {
            PopupCard {
                val options = listOf("新建文件", "新建文件夹", "导入文件", "设备文件") + if (current == null) emptyList()
                    else listOf("重命名", "复制到（相对路径）", "移动到（相对路径）", "删除")
                options.forEach { name -> PopupOption(name, null, false) { action(name) } }
            }
        }
        if (rows.isEmpty()) Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (state.loading) "加载中…" else "空文件夹", color = palette.textMuted, fontSize = DeskType.caption)
            if (!state.loading) {
                DeskPill(
                    "设备文件",
                    color = palette.accent,
                    background = palette.accentSoft,
                    onClick = { deviceWorkspaceOpen = true },
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { event ->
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
        }.focusable(), state = list) {
            items(rows, key = { it.path }, contentType = { if (it.folder) "dir" else "file" }) { row ->
                ExplorerItem(row, row.path == cursor, row.path in open, status[row.path], row.path in state.dirtyPaths,
                    { focus.requestFocus(); activate(row) }, { cursor = row.path; menu = it },
                    // 展开/收起子项时新行淡入、其余行平滑让位；不使用退出淡出，避免消失项叠到让位中的行上。
                    Modifier.animateItem(fadeInSpec = deskTween(150), placementSpec = deskTween(200), fadeOutSpec = null))
            }
        }
    }
    // 设备文件入口：未授权先展示权限说明，选定目录后复用现有工作副本/同步并切换工作区，不改变文件树本身。
    if (deviceWorkspaceOpen) {
        DeviceWorkspaceFlow(graph = graph, onClose = { deviceWorkspaceOpen = false }, onBound = { deviceWorkspaceOpen = false })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ExplorerItem(row: ExplorerRow, selected: Boolean, expanded: Boolean, status: String?, dirty: Boolean,
                         activate: () -> Unit, menu: (Rect) -> Unit, modifier: Modifier = Modifier) {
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
        deskTween(130), label = "文件树选中背景")
    val marker = animateFloatAsState(if (selected) 1f else 0f, deskTween(130), label = "文件树选中标记")
    Row(modifier.fillMaxWidth().height(27.dp).onGloballyPositioned { bounds = it.boundsInWindow() }
        .background(background)
        .drawBehind {
            for (i in 0 until minOf(row.depth, 7)) {
                val x = (11 + i * 13).dp.toPx()
                drawLine(p.strong.copy(alpha = 0.45f), Offset(x, 0f), Offset(x, size.height))
            }
            if (marker.value > 0f) drawLine(p.accent.copy(alpha = marker.value), Offset.Zero, Offset(0f, size.height), 4.dp.toPx())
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
        }.combinedClickable(onClick = activate, onLongClick = { menu(bounds) })
        .padding(start = (4 + indent).dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (row.folder) {
            Icon(Icons.Rounded.KeyboardArrowRight, if (expanded) "折叠" else "展开",
                Modifier.size(16.dp).graphicsLayer { rotationZ = angle }, tint = p.textSecondary)
        } else {
            val (icon, tint) = when (row.path.substringAfterLast('.').lowercase()) {
                "kt", "kts", "java", "js", "ts", "py", "html", "css", "sh" -> Icons.Rounded.Code to p.cdp
                "json", "toml", "xml", "yaml", "yml", "properties" -> Icons.Rounded.Settings to p.approval
                "png", "jpg", "jpeg", "gif", "webp" -> Icons.Rounded.Image to p.accent
                "docx", "pdf", "md", "txt" -> Icons.Rounded.Description to p.accent
                else -> Icons.Rounded.InsertDriveFile to p.textMuted
            }
            Icon(icon, null, Modifier.size(15.dp), tint = tint)
        }
        Text(row.label, Modifier.weight(1f).padding(start = 4.dp), color = if (status != null) p.approval else p.textPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = DeskType.caption)
        if (dirty || status != null) Text(if (dirty) "●" else status.orEmpty(), color = p.approval, fontSize = DeskType.micro)
    }
}
