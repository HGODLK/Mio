package com.deskone.ui

import androidx.compose.runtime.*
import com.deskone.AppGraph
import com.deskone.ui.chat.openWorkspaceFile

@Composable
internal fun FileChooser(graph: AppGraph, dismiss: () -> Unit, insert: ((String) -> Unit)? = null) {
    val project = remember { graph.threads.currentProject() }
    val paths by produceState<List<String>?>(null, project.id) {
        value = graph.workspace.pathsForPicker(project)
    }
    val verb = if (insert == null) "打开" else "引用"
    SearchChooser("$verb · ${project.name} / 搜索文件路径", dismiss) { query ->
        val files = paths
        if (files == null) listOf(Entry("正在读取工作区…", "") {})
        else remember(files, query) {
            val needle = query.trim()
            files.asSequence().filter { it.contains(needle, true) }
                .sortedBy { !it.substringAfterLast('/').startsWith(needle, true) }
                .take(100).map { path ->
                    Entry(path.substringAfterLast('/'), path.substringBeforeLast('/', "根目录")) {
                        if (graph.threads.selectedProjectId.value != project.id) {
                            graph.shell.showToast("工作区已切换，请重新选择")
                        } else if (insert != null) {
                            insert(path)
                        } else if (graph.workspace.state.value.editorDirty) {
                            graph.shell.showToast("编辑器有未保存的改动，请先保存")
                        } else {
                            openWorkspaceFile(graph, path)
                        }
                    }
                }.toList()
        }
    }
}
