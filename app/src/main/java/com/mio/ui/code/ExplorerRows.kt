package com.mio.ui.code

import com.mio.core.model.WorkspaceFile

internal data class FileOp(val title: String, val source: String?)
internal data class ExplorerRow(val path: String, val label: String, val depth: Int, val folder: Boolean, val parent: String)

internal fun explorerRows(dirs: Map<String, List<WorkspaceFile>>, open: Set<String>, compact: Boolean = true): List<ExplorerRow> {
    val rows = mutableListOf<ExplorerRow>()
    fun visit(parent: String, depth: Int) {
        for (file in dirs[parent].orEmpty()) {
            var path = file.relativePath
            if (file.isDirectory) {
                while (compact && path in open) {
                    val single = dirs[path]?.singleOrNull()?.takeIf { it.isDirectory } ?: break
                    if (!single.relativePath.startsWith("$path/")) break
                    path = single.relativePath
                }
            }
            rows += ExplorerRow(path, if (parent.isEmpty()) path else path.removePrefix("$parent/"), depth, file.isDirectory, parent)
            if (file.isDirectory && path in open) visit(path, depth + 1)
        }
    }
    visit("", 0)
    return rows
}
