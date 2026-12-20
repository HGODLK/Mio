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
import com.deskone.ui.code.ExplorerItem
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
    val folders = remember(files) { officeFolders(files.map { it.relativePath }) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    AnchoredPopup(choosing, { choosing = false }, anchor, Modifier.width(294.dp), alignEnd = false) {
        val dirs by produceState(folders, project, folders) {
            value = (folders + controller.folders(project)).distinct().sorted()
        }
        FolderTree(dirs, folder) {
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
private fun FolderTree(paths: List<String>, current: String, choose: (String) -> Unit) {
    var expanded by remember(current) { mutableStateOf(officeFolders(listOf(current)).toSet() + "") }
    var query by remember { mutableStateOf("") }
    val groups = remember(paths) {
        paths.map { WorkspaceFile(it, isDirectory = true) }.groupBy { it.relativePath.substringBeforeLast('/', "") }
    }
    val rows = remember(groups, expanded, query) {
        if (query.isNotBlank()) paths.filter { it.contains(query.trim(), true) }.map { ExplorerRow(it, it, 0, true, "") }
        else listOf(ExplorerRow("", "工作区", 0, true, "")) +
            if ("" in expanded) explorerRows(groups, expanded).map { it.copy(depth = it.depth + 1) } else emptyList()
    }
    val palette = LocalDeskPalette.current
    WindowGlass(shape = androidx.compose.foundation.shape.RoundedCornerShape(DeskGlassDefaults.MenuCornerRadius)) {
        Column(Modifier.fillMaxWidth().padding(8.dp)) {
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = {
                Text("搜索目录", fontSize = DeskType.caption)
            }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 248.dp)) {
                if (rows.isEmpty()) item { Text("未找到目录", color = palette.textMuted, modifier = Modifier.padding(8.dp)) }
                items(rows, key = { it.path }) { row ->
                    val branch = query.isBlank() && !groups[row.path].isNullOrEmpty()
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        ExplorerItem(row, current == row.path, row.path in expanded, null, false, {
                            if (!branch) choose(row.path)
                            else expanded = if (row.path in expanded) expanded - row.path else expanded + row.path
                        }, { choose(row.path) }, Modifier.weight(1f))
                        Text("选定", color = palette.accent, fontSize = DeskType.caption,
                            modifier = Modifier.clickable { choose(row.path) }.padding(9.dp))
                    }
                }
            }
        }
    }
}
