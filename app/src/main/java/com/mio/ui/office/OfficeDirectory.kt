package com.mio.ui.office

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.mio.core.model.WorkspaceFile
import com.mio.theme.*
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter
import com.mio.ui.components.WindowGlass
import com.mio.ui.components.DeskGlassDefaults
import com.mio.ui.code.ExplorerList
import com.mio.ui.code.ExplorerRow
import com.mio.ui.code.explorerRows
import androidx.compose.ui.geometry.Rect

internal fun officeFolders(paths: List<String>): List<String> = paths.flatMap { path ->
    path.indices.filter { path[it] == '/' }.map { path.substring(0, it) }
}.distinct().sorted()

internal fun inDirectory(path: String, folder: String?): Boolean =
    folder == null || path.substringBeforeLast('/', "") == folder

@Composable
internal fun OfficeDirectory(controller: com.mio.state.OfficeController, project: String, files: List<WorkspaceFile>, selected: String?, quote: (String) -> com.mio.ui.quote.QuotePayload?, open: (String) -> Unit) {
    var query by remember(project) { mutableStateOf("") }
    var folder by remember(project) { mutableStateOf<String?>(null) }
    var choosing by remember(project) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    AnchoredPopup(choosing, { choosing = false }, anchor, Modifier.width(300.dp), alignEnd = false) {
        val tree by controller.folderTree.collectAsState()
        FolderTree(tree, folder.orEmpty()) {
            folder = it
            query = ""
            choosing = false
        }
    }
    val visible = remember(files, query, folder) {
        files.filter { inDirectory(it.relativePath, folder) && it.relativePath.contains(query.trim(), true) }
    }
    val palette = LocalDeskPalette.current
    val list = key(project, folder, query) { androidx.compose.foundation.lazy.rememberLazyListState() }
    var compact by remember { mutableStateOf(false) }
    val progress by androidx.compose.animation.core.animateFloatAsState(
        if (compact) 0f else 1f, com.mio.motion.deskTween(240), label = "目录折叠")
    Box(Modifier.width(44.dp + 144.dp * progress).fillMaxHeight().background(palette.low).clipToBounds()) {
        if (progress < 1f) Text("›", color = palette.accent,
            modifier = Modifier.graphicsLayer { alpha = 1f - progress }.clickable { compact = false }.padding(14.dp))
        if (progress == 0f) return@Box
        Column(Modifier.fillMaxSize().wrapContentWidth(Alignment.Start, unbounded = true).width(188.dp)
            .graphicsLayer { alpha = progress; translationX = -18.dp.toPx() * (1f - progress) }.padding(6.dp)) {
            Text("‹  ${folder?.ifEmpty { "根目录" } ?: "整个工作区"}  ·  ${visible.size}", color = palette.accent,
                maxLines = 2, modifier = Modifier.fillMaxWidth().clickable { compact = !compact }.padding(8.dp))
            Text("选择文件夹", color = palette.textSecondary, fontSize = DeskType.detail,
                modifier = BoundsReporter { anchor = it }.fillMaxWidth().clickable { choosing = true }.padding(8.dp))
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索目录或文件", fontSize = DeskType.caption) }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            key(folder, query) {
                val index = remember(visible, selected) { visible.indexOfFirst { it.relativePath == selected } }
                LazyColumn(Modifier.fillMaxSize().officeSelection(list, index), state = list) {
                    if (visible.isEmpty()) item { Text("没有匹配文件", color = palette.textMuted, modifier = Modifier.padding(8.dp)) }
                    items(visible, key = { it.relativePath }) { file ->
                        OfficeFileRow(file, file.relativePath == selected, { quote(file.relativePath) }) {
                            if (file.relativePath != selected) open(file.relativePath)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderTree(tree: com.mio.state.OfficeController.Tree?, current: String, choose: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(officeFolders(listOf(current)).toSet() + current) }
    var selected by remember { mutableStateOf(current) }
    var query by remember { mutableStateOf("") }
    val files = tree?.files
    val groups = tree?.groups.orEmpty()
    val rows = remember(groups, expanded, query) {
        if (query.isBlank()) explorerRows(groups, expanded).filterNot { it.path.substringAfterLast("/").startsWith("~$") }
        else files.orEmpty().filter { it.isDirectory && it.relativePath.contains(query.trim(), true) }
            .map { ExplorerRow(it.relativePath, it.relativePath, 0, true, "") }
    }
    val palette = LocalDeskPalette.current
    WindowGlass(animateSize = false, shape = androidx.compose.foundation.shape.RoundedCornerShape(DeskGlassDefaults.MenuCornerRadius)) {
        Column(Modifier.fillMaxWidth().padding(6.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("整个工作区", fontSize = DeskType.caption, color = palette.accent, modifier = Modifier.clickable { choose(null) }.padding(8.dp))
                Text("根目录", fontSize = DeskType.caption, color = palette.textPrimary,
                    modifier = Modifier.weight(1f).clickable { choose("") }.padding(8.dp))
                Text("选中目录", fontSize = DeskType.caption, color = palette.accent,
                    modifier = Modifier.clickable { choose(selected) }.padding(8.dp))
            }
            androidx.compose.foundation.text.BasicTextField(
                query, { query = it }, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.caption),
                modifier = Modifier.fillMaxWidth().background(palette.high.copy(alpha = .55f),
                    androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(8.dp),
                decorationBox = { field ->
                    if (query.isEmpty()) Text("搜索目录", color = palette.textMuted, fontSize = DeskType.caption)
                    field()
                },
            )
            Spacer(Modifier.height(4.dp))
            if (files == null) Text("正在加载…", color = palette.textMuted, fontSize = DeskType.caption)
            else {
                if (rows.isEmpty()) Text("没有匹配项", color = palette.textMuted, fontSize = DeskType.caption)
                ExplorerList(rows, expanded, selected, Modifier.fillMaxWidth().heightIn(max = 265.dp),
                    menu = { row, _ -> choose(if (row.folder) row.path else row.parent) }) { row ->
                    selected = if (row.folder) row.path else row.parent
                    if (row.folder && query.isBlank()) {
                        if (row.path in expanded) expanded = expanded - row.path
                        else {
                            expanded = expanded + row.path
                            val chain = explorerRows(groups, expanded).filterNot { it.path.substringAfterLast("/").startsWith("~$") }.firstOrNull { it.path.startsWith(row.path + "/") && it.parent == row.parent }
                            if (chain != null) {
                                selected = chain.path
                                expanded = expanded + chain.path
                            }
                        }
                    }
                }
            }
            Text(selected.ifBlank { "工作区根目录" }, color = palette.textSecondary, fontSize = DeskType.micro,
                maxLines = 2, modifier = Modifier.padding(6.dp))
        }
    }
}
