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

internal fun officeFolders(paths: List<String>): List<String> = paths.flatMap { path ->
    path.indices.filter { path[it] == '/' }.map { path.substring(0, it) }
}.distinct().sorted()

@Composable
internal fun OfficeDirectory(project: String, files: List<WorkspaceFile>, selected: String?, open: (String) -> Unit) {
    var query by remember(project) { mutableStateOf("") }
    var folder by remember(project) { mutableStateOf("") }
    var choosing by remember(project) { mutableStateOf(false) }
    val folders = remember(files) { officeFolders(files.map { it.relativePath }) }
    if (choosing) FolderTree(folders, folder, { choosing = false }) {
        folder = it
        query = ""
        choosing = false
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
            modifier = Modifier.fillMaxWidth().clickable { choosing = true }.padding(8.dp))
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索目录或文件", fontSize = DeskType.caption) }, modifier = Modifier.fillMaxWidth())
        key(folder, query) {
            LazyColumn(Modifier.fillMaxSize()) {
                    if (visible.isEmpty()) item { Text("没有匹配文件", color = palette.textMuted, modifier = Modifier.padding(8.dp)) }
                    items(visible, key = { it.relativePath }) { file ->
                        OfficeFileRow(file, file.relativePath == selected) { open(file.relativePath) }
                    }
            }
        }
    }
}

@Composable
private fun FolderTree(paths: List<String>, current: String, close: () -> Unit, choose: (String) -> Unit) {
    var selected by remember { mutableStateOf(current) }
    var expanded by remember { mutableStateOf(paths.filter { current.startsWith("$it/") }.toSet()) }
    var query by remember { mutableStateOf("") }
    val groups = remember(paths) { paths.map { WorkspaceFile(it, isDirectory = true) }.groupBy { it.relativePath.substringBeforeLast('/', "") } }
    val rows = remember(groups, expanded, query) {
        if (query.isBlank()) com.deskone.ui.code.explorerRows(groups, expanded)
        else paths.filter { it.contains(query.trim(), true) }.map { com.deskone.ui.code.ExplorerRow(it, it, 0, true, "") }
    }
    com.deskone.ui.components.DeskModalDialog(close, Modifier.widthIn(max = 430.dp).fillMaxWidth(.94f)) { dismiss ->
        Text("选择文件夹", color = LocalDeskPalette.current.textPrimary, fontSize = DeskType.title)
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索目录") }, modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).weight(1f, fill = false)) {
            item { TextButton({ selected = "" }) { Text("工作区根目录") } }
            items(rows, key = { it.path }) { row ->
                com.deskone.ui.code.ExplorerItem(row, selected == row.path, row.path in expanded, null, false, {
                    selected = row.path
                    expanded = if (selected in expanded) expanded - selected else expanded + selected
                }, { selected = row.path })
            }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(selected.ifBlank { "工作区" }, Modifier.weight(1f), maxLines = 2, color = LocalDeskPalette.current.textSecondary)
            TextButton(dismiss) { Text("取消") }
            TextButton({ choose(selected) }) { Text("选择") }
        }
    }
}
