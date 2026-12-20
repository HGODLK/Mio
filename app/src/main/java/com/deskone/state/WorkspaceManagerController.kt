package com.deskone.state

import android.content.Context
import android.net.Uri
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.data.storage.DeviceAccessState
import com.deskone.data.storage.DeviceDirectoryRepository
import com.deskone.data.storage.DeviceListing
import com.deskone.data.storage.DeviceLocation
import com.deskone.data.storage.DevicePathPolicy
import com.deskone.data.storage.DeviceStorageAccess
import com.deskone.data.workspace.DeviceWorkspaceSource
import com.deskone.data.workspace.SafWorkspaceSyncManager
import com.deskone.data.workspace.WorkspaceRepository
import com.deskone.data.workspace.WorkspaceSyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * 工作区管理入口：记录、切换、外部目录工作副本同步与设备共享存储浏览。
 * 设备存储能力由本控制器持有，避免把 SAF、权限和文件 IO 细节塞进侧栏或 AppRoot。
 */
class WorkspaceManagerController(
    private val context: Context,
    private val repository: WorkspaceRepository,
    private val threads: ThreadRepository,
    private val scope: CoroutineScope,
    private val workbench: WorkspaceWorkbenchController,
) {
    private val sync = SafWorkspaceSyncManager(context, repository, scope)
    private val deviceAccess = DeviceStorageAccess(context)
    private val deviceDirectories = DeviceDirectoryRepository(context)
    val syncStates: StateFlow<Map<String, WorkspaceSyncState>> = sync.states

    /** 设备共享存储授权状态；界面据此显示授权说明、目录选择器或错误提示。 */
    val deviceAccessState: StateFlow<DeviceAccessState> = deviceAccess.state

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

    /** 从系统授权页返回后由 Activity/Compose 生命周期 ON_RESUME 调用，重新查询授权状态。 */
    fun refreshDeviceAccess(): DeviceAccessState = deviceAccess.refresh()

    /**
     * 打开系统“所有文件访问权限”设置页（Android 11+）。
     * 应用专属页不可用时由 DeviceStorageAccess 回退到全局列表页；返回 false 表示系统页面无法打开。
     */
    fun openDeviceAccessSettings(): Boolean = deviceAccess.openAllFilesAccessSettings()

    /** 探测设备存储入口：内部存储、下载、文档、图片、视频以及存在时的 SD 卡。必须在协程中调用。 */
    suspend fun deviceEntries(): List<DeviceLocation> = deviceDirectories.locations()

    /** 读取设备单层目录；隐藏文件过滤、目录排序与受限目录过滤由仓库和纯策略完成，支持协程取消。 */
    suspend fun listDeviceDirectory(path: String, showHidden: Boolean = false): Result<DeviceListing> =
        deviceDirectories.list(path, showHidden)

    /** 在设备当前目录下新建文件夹，成功返回新目录绝对路径。 */
    suspend fun createDeviceFolder(parentPath: String, name: String): Result<String> =
        deviceDirectories.createFolder(parentPath, name)

    /** 已绑定工作区对应的设备源目录；SAF 工作区、本地工作区返回 null。 */
    fun deviceSourcePath(project: Project): String? = DeviceWorkspaceSource.decode(project.sourceTreeUri)

    /**
     * 将用户明确选择的设备目录设为当前工作区，复用外部目录工作副本与同步机制。
     * 同一设备目录重复选择时复用已有工作区记录；只有这里选中的目录会同步，Agent 始终只操作 rootfs 内工作副本。
     */
    fun setDeviceWorkspace(path: String): Project {
        val state = deviceAccess.refresh()
        require(state.granted) { "尚未获得设备存储访问权限，请先前往授权" }
        val canonical = runCatching { File(path).canonicalPath }.getOrDefault(path)
        val normalized = DevicePathPolicy.normalize(canonical)
        require(DevicePathPolicy.isAllowedStoragePath(normalized)) { "只能绑定设备共享存储中的文件夹" }
        require(!DevicePathPolicy.isRestricted(path) && !DevicePathPolicy.isRestricted(normalized)) {
            "不能将 Android/data、Android/obb 等系统受限目录设为工作区"
        }
        val existing = repository.findDeviceWorkspace(normalized)
        val project = existing ?: repository.addDeviceWorkspace(DevicePathPolicy.displayName(normalized), normalized)
        threads.setProjects(repository.projects)
        threads.selectProject(project.id)
        sync.syncAsync(project)
        return project
    }

    fun rename(projectId: String, name: String) {
        threads.setProjects(repository.renameWorkspace(projectId, name))
    }

    /** 先断开旧目录的运行实例，保留历史标识，后续恢复时使用默认工作区目录。 */
    fun deleteWorkspace(id: String, keepThreads: Boolean, agent: AgentChatController) {
        val target = threads.project(id) ?: return
        val home = threads.projects.value.firstOrNull { it.storageKind == com.deskone.core.model.WorkspaceStorageKind.DEFAULT }?.id ?: return
        if (id == home || threads.project(home) == null ||
            target.storageKind == com.deskone.core.model.WorkspaceStorageKind.DEFAULT) return
        if (threads.currentProject().id == id) threads.selectProject(home)
        val members = threads.threads.value.filter { it.projectId == id }
        if (keepThreads) {
            members.forEach { member ->
                agent.detachForWorkspaceMove(member.id)
                threads.updateThread(member.id) {
                    it.copy(projectId = home, prepared = false,
                        remoteSessionId = if (it.prepared) null else it.remoteSessionId)
                }
            }
            threads.flushPersist()
        } else {
            members.forEach { agent.deleteThread(it.id) }
        }
        remove(id)
    }

    /** 移除记录不删除用户原目录；工作副本暂留，避免误删尚未同步内容。 */
    fun remove(projectId: String) {
        if (threads.threads.value.any { it.projectId == projectId && !it.archived }) return
        val before = repository.projects.size
        val remaining = repository.removeWorkspace(projectId)
        threads.setProjects(remaining)
        // 仅在工作区记录确实被移除且列表中已不存在时，清理侧栏展示状态（折叠/显示全部）的持久化记忆。
        if (remaining.size < before && remaining.none { it.id == projectId }) {
            workbench.forget(projectId)
            WorkspacePresentation.forget(context.applicationContext ?: context, projectId)
        }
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
