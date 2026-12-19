package com.deskone.state

import android.content.Context
import android.net.Uri
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.data.workspace.SafWorkspaceSyncManager
import com.deskone.data.workspace.WorkspaceRepository
import com.deskone.data.workspace.WorkspaceSyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** 工作区管理入口：记录、切换与外部目录工作副本同步，避免把 SAF 细节塞进侧栏或 AppRoot。 */
class WorkspaceManagerController(
    context: Context,
    private val repository: WorkspaceRepository,
    private val threads: ThreadRepository,
    private val scope: CoroutineScope,
) {
    private val sync = SafWorkspaceSyncManager(context, repository, scope)
    val syncStates: StateFlow<Map<String, WorkspaceSyncState>> = sync.states

    fun addLocal(name: String): Project {
        val project = repository.addLocalWorkspace(name)
        threads.setProjects(repository.projects)
        return project
    }

    fun addExternal(treeUri: Uri, displayName: String): Project {
        val project = repository.addExternalWorkspace(displayName, treeUri)
        threads.setProjects(repository.projects)
        threads.selectProject(project.id)
        sync.syncAsync(project)
        return project
    }

    fun rename(projectId: String, name: String) {
        threads.setProjects(repository.renameWorkspace(projectId, name))
    }

    /** 移除记录不删除用户原目录；工作副本暂留，避免误删尚未同步内容。 */
    fun remove(projectId: String) {
        if (threads.threads.value.any { it.projectId == projectId && !it.archived }) return
        threads.setProjects(repository.removeWorkspace(projectId))
    }

    fun sync(project: Project) {
        if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) sync.syncAsync(project)
    }

    fun resolveConflict(project: Project, path: String, keepSource: Boolean) {
        sync.resolveConflict(project, path, keepSource)
    }

    fun syncCurrentIfExternal() {
        val project = threads.currentProject()
        if (project.storageKind == WorkspaceStorageKind.SAF_WORKING_COPY) sync.syncAsync(project)
    }
}
