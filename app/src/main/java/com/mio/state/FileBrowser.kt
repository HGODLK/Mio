package com.mio.state

import com.mio.core.model.Project
import com.mio.core.model.WorkspaceStorageKind
import com.mio.data.storage.DevicePathPolicy
import com.mio.data.workspace.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 临时目录只供文件窗口使用，工作区的编辑器、草稿和 Agent 目录始终独立。 */
class FileBrowser(
    private val workspace: WorkspaceController,
    repository: WorkspaceRepository,
    scope: CoroutineScope,
) {
    private val local = WorkspaceController(repository, scope, null)
    private val selected = MutableStateFlow(workspace)
    val editor = selected.asStateFlow()

    fun browse(path: String) {
        val directory = browsingDirectory(path)
        if (workspace.state.value.rootPath == directory.relativePath) {
            follow()
            return
        }
        if (local.currentProject() == directory) local.refresh() else local.setProject(directory)
        selected.value = local
    }

    fun follow(refresh: Boolean = true) {
        selected.value = workspace
        if (refresh) workspace.refresh()
    }

    fun onWorkspaceSelected(project: Project) {
        val old = workspace.currentProject()
        if (old?.id != project.id || old.guestPath != project.guestPath) follow(false)
        workspace.setProject(project)
    }
}

internal fun browsingDirectory(path: String): Project {
    val normalized = DevicePathPolicy.normalize(path)
    require(DevicePathPolicy.isDirectPath(normalized)) { "无法浏览该目录" }
    return Project(id = "browse:$normalized", name = DevicePathPolicy.displayName(normalized),
        relativePath = normalized, guestPath = normalized, storageKind = WorkspaceStorageKind.DEVICE_DIRECT,
        locationLabel = normalized, browserOnly = true)
}
