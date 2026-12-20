package com.mio.state

import com.mio.core.model.WorkspaceFile

internal fun Map<String, List<WorkspaceFile>>.refreshBranch(
    path: String,
    children: List<WorkspaceFile>,
): Map<String, List<WorkspaceFile>> {
    val previous = this[path].orEmpty()
    if (this[path] == children) return this
    val folders = children.filter { it.isDirectory }.mapTo(hashSetOf()) { it.relativePath }
    val removed = previous.filter { it.isDirectory && it.relativePath !in folders }.map { it.relativePath }
    if (removed.isEmpty()) return this + (path to children)
    return filterKeys { key -> removed.none { key == it || key.startsWith("$it/") } } + (path to children)
}
