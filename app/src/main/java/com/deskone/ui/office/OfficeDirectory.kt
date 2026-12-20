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
    val visible = remember(files, query, folder) {
        files.filter { (folder.isEmpty() || it.relativePath.startsWith("$folder/")) && it.relativePath.contains(query.trim(), true) }
    }
    val palette = LocalDeskPalette.current
    var compact by remember { mutableStateOf(false) }
    Column(Modifier.width(if (compact) 44.dp else 188.dp).fillMaxHeight().background(palette.low).padding(6.dp)) {
        Text(if (compact) "›" else "‹  ${folder.ifEmpty { "工作区" }}  ·  ${visible.size}", color = palette.accent,
            maxLines = 2, modifier = Modifier.fillMaxWidth().clickable { compact = !compact }.padding(8.dp))
        if (compact) return@Column
        Text(if (choosing) "返回文件" else "选择文件夹", color = palette.textSecondary, fontSize = DeskType.detail,
            modifier = Modifier.fillMaxWidth().clickable { choosing = !choosing; query = "" }.padding(8.dp))
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索目录或文件", fontSize = DeskType.caption) }, modifier = Modifier.fillMaxWidth())
        key(folder, choosing, query) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (choosing) {
                    items(listOf("") + folders.filter { it.contains(query.trim(), true) }) { path ->
                        Text(path.ifEmpty { "全部文件夹" }, color = if (path == folder) palette.accent else palette.textPrimary,
                            fontSize = DeskType.detail, modifier = Modifier.fillMaxWidth().clickable {
                                folder = path; choosing = false; query = ""
                            }.padding(10.dp))
                    }
                } else {
                    if (visible.isEmpty()) item { Text("没有匹配文件", color = palette.textMuted, modifier = Modifier.padding(8.dp)) }
                    items(visible, key = { it.relativePath }) { file ->
                        OfficeFileRow(file, file.relativePath == selected) { open(file.relativePath) }
                    }
                }
            }
        }
    }
}
