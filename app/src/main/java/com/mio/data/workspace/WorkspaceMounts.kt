package com.mio.data.workspace

import com.mio.core.model.Project
import com.mio.core.model.WorkspaceStorageKind
import com.mio.data.storage.DevicePathPolicy
import java.io.File

internal fun validWorkspacePath(path: String) =
    DevicePathPolicy.isDirectPath(path) && ':' !in path && !path.endsWith('!') &&
        path !in setOf("/storage/emulated", "/storage/self") && path.none { it.isISOControl() }

internal fun Project.directPath(): String? =
    guestPath?.takeIf { storageKind == WorkspaceStorageKind.DEVICE_DIRECT && !browserOnly && validWorkspacePath(it) }

internal fun readableWorkspace(path: String): Boolean = runCatching {
    val file = File(path)
    validWorkspacePath(path) && file.canonicalPath == path && file.isDirectory && file.canRead()
}.getOrDefault(false)

// 仅工作区模式只绑定当前目录及其旧会话路径，不能顺带暴露卷根或其他工作区。
internal fun workspaceBinds(
    projects: List<Project>, selectedId: String?, full: Boolean, readable: (String) -> Boolean = ::readableWorkspace,
): List<String> = buildList {
    for (project in projects) {
        if (!full && project.id != selectedId) continue
        val path = project.directPath() ?: continue
        if (!project.id.matches(Regex("[a-zA-Z0-9_-]+")) || !readable(path)) continue
        if (!full) add(path)
        add("$path:/root/workspaces/${project.id}")
    }
}

// 同路径的两个工作区仍有不同的旧会话别名，切换时也必须重新核对挂载。
internal data class WorkspaceMount(val full: Boolean, val path: String? = null, val id: String? = null) {
    companion object {
        @Volatile var active = WorkspaceMount(false)

        fun expected(full: Boolean, project: Project?): WorkspaceMount {
            val path = project?.directPath()
            return if (full || path == null) WorkspaceMount(full) else WorkspaceMount(false, path, project.id)
        }
    }
}
