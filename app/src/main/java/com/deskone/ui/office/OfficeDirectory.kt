package com.deskone.ui.office

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deskone.core.model.WorkspaceFile
import com.deskone.theme.*
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.BoundsReporter
import com.deskone.ui.components.WindowGlass
import com.deskone.ui.components.DeskGlassDefaults
import com.deskone.ui.code.ExplorerList
import androidx.compose.animation.animateContentSize
import com.deskone.motion.deskTween
import com.deskone.ui.code.ExplorerRow
import com.deskone.ui.code.explorerRows
import androidx.compose.ui.geometry.Rect

internal fun officeFolders(paths: List<String>): List<String> = paths.flatMap { path ->
    path.indices.filter { path[it] == '/' }.map { path.substring(0, it) }
}.distinct().sorted()

@Composable
internal fun OfficeDirectory(controller: com.deskone.state.OfficeController, project: String, files: List<WorkspaceFile>, selected: String?, open: (String) -> Unit) {
    var query by remember(project) { mutableStateOf("") }
    var folder by remember(project) { mutableStateOf("") }
    var choosing by remember(project) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    AnchoredPopup(choosing, { choosing = false }, anchor, Modifier.width(254.dp), alignEnd = false) {
        val tree by produceState<List<WorkspaceFile>?>(null, project) {
            value = controller.treeFiles(project)
        }
        FolderTree(tree, folder) {
            folder = it
            query = ""
            choosing = false
        }
    }
    val visible = remember(files, query, folder) {
        files.filter { (folder.isEmpty() || it.relativePath.startsWith("$folder/")) && it.relativePath.contains(query.trim(), true) }
    }
    val palette = LocalDeskPalette.current
    var compact by remember { mutableStateOf(false) }
    Column(Modifier.width(if (compact) 44.dp else 188.dp).fillMaxHeight().background(palette.low).padding(6.dp)) {
        Text(if (compact) "›" else "‹  ${folder.ifEmpty { "工作区" }}  ·  ${visible.size}", color = palette.accent,
            maxLines = 2, modifier = Modifier.fillMaxWidth().clickable { compact = !compact }.padding(8.dp))
        if (compact) return@Column
        Text("选择文件夹", color = palette.textSecondary, fontSize = DeskType.detail,
            modifier = BoundsReporter { anchor = it }.fillMaxWidth().clickable { choosing = true }.padding(8.dp))
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索目录或文件", fontSize = DeskType.caption) }, modifier = Modifier.fillMaxWidth())
        key(folder, query) {
            val list = androidx.compose.foundation.lazy.rememberLazyListState()
            val index = remember(visible, selected) { visible.indexOfFirst { it.relativePath == selected } }
            LazyColumn(Modifier.fillMaxSize().officeSelection(list, index), state = list) {
                if (visible.isEmpty()) item { Text("没有匹配文件", color = palette.textMuted, modifier = Modifier.padding(8.dp)) }
                items(visible, key = { it.relativePath }) { file ->
                    OfficeFileRow(file, file.relativePath == selected) {
                        if (file.relativePath != selected) open(file.relativePath)
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderTree(files: List<WorkspaceFile>?, current: String, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(officeFolders(listOf(current)).toSet() + current) }
    var selected by remember { mutableStateOf(current) }
    var query by remember { mutableStateOf("") }
    val groups = remember(files) {
        files.orEmpty().groupBy { it.relativePath.substringBeforeLast('/', "") }
    }
    val rows = remember(groups, expanded, query) {
        if (query.isBlank()) explorerRows(groups, expanded)
        else files.orEmpty().filter { it.isDirectory && it.relativePath.contains(query.trim(), true) }
            .map { ExplorerRow(it.relativePath, it.relativePath, 0, true, "") }
    }
    val palette = LocalDeskPalette.current
    WindowGlass(shape = androidx.compose.foundation.shape.RoundedCornerShape(DeskGlassDefaults.MenuCornerRadius)) {
        Column(Modifier.fillMaxWidth().animateContentSize(deskTween(200)).padding(6.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("工作区", fontSize = DeskType.caption, color = palette.textPrimary,
                    modifier = Modifier.weight(1f).clickable { selected = ""; query = "" }.padding(8.dp))
                Text("选择此目录", fontSize = DeskType.caption, color = palette.accent,
                    modifier = Modifier.clickable { choose(selected) }.padding(8.dp))
            }
            androidx.compose.foundation.text.BasicTextField(
                query, { query = it }, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.caption),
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
                            val chain = explorerRows(groups, expanded).firstOrNull { it.path.startsWith(row.path + "/") && it.parent == row.parent }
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
