package com.mio.ui

import androidx.compose.runtime.*
import com.mio.AppGraph
import com.mio.core.model.AgentFileAccessMode
import com.mio.ui.chat.openWorkspaceFile

@Composable
internal fun FileChooser(graph: AppGraph, dismiss: () -> Unit, insert: ((String) -> Unit)? = null) {
    val browser by graph.fileBrowser.editor.collectAsState()
    val editor = if (insert == null) browser else graph.workspace
    val editorState by editor.state.collectAsState()
    val project = editor.currentProject() ?: graph.threads.currentProject()
    val accessMode by graph.features.fileAccessMode.collectAsState()
    val whitelist by graph.features.selectedFiles.collectAsState()
    val materialized by graph.features.materializedSelectedPaths.collectAsState()
    // “仅读取选择文件”档：全局白名单副本与工作区文件一起可引用；只用于插入路径，不给“打开文件”对话框混入 guest 路径。
    // 只提供确实存在于 guest 的副本：导入失败/尚未就绪的条目不进列表，避免把不存在的路径发给 Agent。
    val whitelistPaths = remember(whitelist, materialized, accessMode, insert) {
        if (insert != null && accessMode == AgentFileAccessMode.SELECTED_FILES) {
            whitelist.filter { it.guestPath in materialized }.associate { it.guestPath to it.name }
        } else emptyMap()
    }
    val paths by produceState<List<String>?>(null, project.id, editorState.treeVersion, whitelistPaths) {
        value = null
        value = (whitelistPaths.keys + editor.pathsForPicker(project)).distinct()
            .filterNot(com.mio.data.workspace.OfficeFileTypes::isLockFile)
    }
    val verb = if (insert == null) "打开" else "引用"
    SearchChooser("$verb · ${project.name} / 搜索文件路径", dismiss) { query ->
        val files = paths
        if (files == null) listOf(Entry("正在读取工作区…", "") {})
        else remember(files, query, project.id, editor) {
            val needle = query.trim()
            files.asSequence().filter { path -> path.contains(needle, true) || whitelistPaths[path]?.contains(needle, true) == true }
                .sortedBy { path -> !(whitelistPaths[path] ?: path.substringAfterLast('/')).startsWith(needle, true) }
                .take(100).map { path ->
                    val whitelistName = whitelistPaths[path]
                    Entry(
                        filePath = whitelistName ?: path,
                        title = whitelistName ?: path.substringAfterLast('/'),
                        hint = if (whitelistName != null) "全局白名单" else path.substringBeforeLast('/', "根目录"),
                    ) {
                        if (editor.currentProject()?.id != project.id || (insert == null && graph.fileBrowser.editor.value !== editor)) {
                            graph.shell.showToast("工作区已切换，请重新选择")
                        } else if (insert != null) {
                            insert(path)
                        } else {
                            openWorkspaceFile(graph.copy(workspace = editor), path, fromBrowser = true)
                        }
                    }
                }.toList()
        }
    }
}
