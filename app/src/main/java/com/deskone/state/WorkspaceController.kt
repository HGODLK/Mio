package com.deskone.state

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.deskone.core.model.FileDiff
import com.deskone.core.model.GitChangeSet
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceFile
import com.deskone.core.model.WorkspaceUiState
import com.deskone.data.workspace.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 代码 Tab 的工作区状态：文件树、编辑器、真实保存、Git 刷新与工作区代次隔离。 */
class WorkspaceController(
    private val repository: WorkspaceRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(WorkspaceUiState())
    val state: StateFlow<WorkspaceUiState> = _state.asStateFlow()
    private var currentProject: Project? = null
    private var projectGeneration = 0L
    private var documentGeneration = 0L
    private var loadedProjectId: String? = null
    private var lastDiskHash: String? = null
    private var fileJob: Job? = null
    private var directoryRequests = HashMap<String, Long>()
    private var directoryGeneration = 0L

    fun currentProject(): Project? = currentProject

    fun setProject(project: Project) {
        if (currentProject?.id == project.id && loadedProjectId == project.id) return
        currentProject = project
        val generation = ++projectGeneration
        documentGeneration++
        fileJob?.cancel()
        directoryRequests.clear()
        directoryGeneration++
        lastDiskHash = null
        _state.value = WorkspaceUiState(projectId = project.id, projectName = project.name, loading = true)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.listChildren(project) }.getOrDefault(emptyList()) to runCatching { repository.changes(project) }.getOrElse { GitChangeSet() }
            }
            if (generation != projectGeneration || currentProject?.id != project.id) return@launch
            loadedProjectId = project.id
            _state.value = WorkspaceUiState(
                projectId = project.id,
                projectName = project.name,
                rootPath = runCatching { repository.root(project).absolutePath }.getOrDefault(""),
                directoryChildren = mapOf("" to result.first),
                git = result.second,
                loading = false,
            )
        }
    }

    /** 展开目录时才读取单层；大目录不会在启动时被递归扫描。 */
    fun loadDirectory(relativeDir: String) {
        val project = currentProject ?: return
        val projectGen = projectGeneration
        val dirGen = directoryGeneration
        if (_state.value.directoryChildren.containsKey(relativeDir)) return
        if (directoryRequests[relativeDir] == dirGen) return
        directoryRequests[relativeDir] = dirGen
        scope.launch {
            val children = withContext(Dispatchers.IO) {
                runCatching { repository.listChildren(project, relativeDir) }.getOrElse { emptyList() }
            }
            if (projectGen != projectGeneration || dirGen != directoryGeneration || currentProject?.id != project.id) return@launch
            _state.update { it.copy(directoryChildren = it.directoryChildren + (relativeDir to children)) }
        }
    }

    suspend fun pathsForPicker(project: Project): List<String> = withContext(Dispatchers.IO) {
        repository.listFiles(project).filterNot { it.isDirectory }.map { it.relativePath }
    }

    fun openFile(path: String) {
        val project = currentProject ?: return
        val projectId = project.id
        val projectGen = projectGeneration
        val generation = ++documentGeneration
        fileJob?.cancel()
        _state.update { it.copy(selectedPath = path, statusMessage = null, editorExternalConflict = false) }
        fileJob = scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                runCatching {
                    val file = repository.safeFile(project, path)
                    val editable = repository.isTextPath(path) && file.isFile && file.length() <= 2_000_000L
                    val text = if (editable) repository.readText(project, path) else ""
                    val hash = if (editable) repository.sha256(file) else null
                    val git = repository.changes(project)
                    EditorSnapshot(editable, text, hash, git.files.firstOrNull { it.path == path }?.diff, git, if (file.isFile) null else "文件不存在或无法读取")
                }.getOrElse { error ->
                    val git = runCatching { repository.changes(project) }.getOrElse { GitChangeSet() }
                    EditorSnapshot(false, "", null, null, git, "无法打开文件：${error.message ?: "读取失败"}")
                }
            }
            if (projectGen != projectGeneration || currentProject?.id != projectId || generation != documentGeneration || _state.value.selectedPath != path) return@launch
            lastDiskHash = snapshot.hash
            _state.update {
                it.copy(
                    selectedPath = path,
                    editorText = snapshot.text,
                    editorOriginal = snapshot.text,
                    editorEditable = snapshot.editable,
                    editorDirty = false,
                    editorExternalConflict = false,
                    selectedDiff = snapshot.diff,
                    git = snapshot.git,
                    statusMessage = snapshot.error,
                )
            }
        }
    }

    fun onEditorChange(text: String) {
        _state.update { it.copy(editorText = text, editorDirty = text != it.editorOriginal) }
    }

    fun saveEditor() {
        val project = currentProject ?: return
        val projectId = project.id
        val projectGen = projectGeneration
        val snapshot = _state.value
        val path = snapshot.selectedPath ?: return
        if (!snapshot.editorEditable) {
            _state.update { it.copy(statusMessage = "二进制文件请在文档工作台查看") }
            return
        }
        if (!snapshot.editorDirty) return
        val expectedHash = lastDiskHash
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = repository.safeFile(project, path)
                    if (!file.isFile) return@runCatching SaveResult(conflict = true, message = "文件已被删除，未写入")
                    val currentHash = repository.sha256(file)
                    if (expectedHash != null && currentHash != expectedHash) {
                        return@runCatching SaveResult(conflict = true, message = "文件已被外部修改，未覆盖磁盘内容；请先重新加载或另存")
                    }
                    repository.writeText(project, path, snapshot.editorText)
                    val newHash = repository.sha256(file)
                    val git = repository.changes(project)
                    SaveResult(
                        git = git, diff = git.files.firstOrNull { it.path == path }?.diff,
                        newHash = newHash, message = "已保存 $path",
                    )
                }.getOrElse { error -> SaveResult(conflict = false, message = "保存失败：${error.message ?: "写入错误"}") }
            }
            if (projectGen != projectGeneration || currentProject?.id != projectId || _state.value.selectedPath != path) return@launch
            if (result.conflict) {
                _state.update { it.copy(editorExternalConflict = true, statusMessage = result.message) }
                return@launch
            }
            result.newHash?.let { lastDiskHash = it }
            _state.update { state ->
                state.copy(
                    git = result.git ?: state.git,
                    selectedDiff = result.diff ?: state.selectedDiff,
                    // 保存期间用户继续输入时保留新草稿；editorOriginal 以实际落盘版本为准。
                    editorOriginal = snapshot.editorText,
                    editorDirty = state.editorText != snapshot.editorText,
                    editorExternalConflict = false,
                    statusMessage = result.message,
                )
            }
        }
    }

    fun reloadSelected() {
        val path = _state.value.selectedPath ?: return
        openFile(path)
    }

    fun refresh(markMessage: Boolean = false) {
        refreshInternal(null, if (markMessage) "工作区与 Git 状态已刷新" else null)
    }

    fun refreshAfterExternalChange(projectId: String, changedPath: String) {
        if (currentProject?.id != projectId) return
        refreshInternal(changedPath, "Agent 已更新 $changedPath")
    }

    private fun refreshInternal(changedPath: String?, successMessage: String?) {
        val project = currentProject ?: return
        val projectId = project.id
        val projectGen = projectGeneration
        val refreshGen = ++directoryGeneration
        directoryRequests.clear()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val rootChildren = repository.listChildren(project)
                val git = repository.changes(project)
                val selected = _state.value.selectedPath
                var diskText: String? = null
                var diskHash: String? = null
                var conflict = false
                var deleted = false
                if (selected != null && repository.isTextPath(selected)) {
                    val file = runCatching { repository.safeFile(project, selected) }.getOrNull()
                    if (file != null && file.isFile) {
                        diskHash = runCatching { repository.sha256(file) }.getOrNull()
                        if (diskHash != lastDiskHash) {
                            if (!_state.value.editorDirty) diskText = runCatching { repository.readText(project, selected) }.getOrNull()
                            else conflict = true
                        }
                    } else if (file != null && !file.isFile) deleted = true
                }
                RefreshResult(rootChildren, git, diskText, diskHash, conflict, deleted, selected)
            }
            if (projectGen != projectGeneration || refreshGen != directoryGeneration || currentProject?.id != projectId) return@launch
            if (result.diskHash != null && !result.conflict) lastDiskHash = result.diskHash
            _state.update { state ->
                val message = when {
                    result.conflict -> "检测到外部修改，已保留编辑器中的未保存内容，未覆盖磁盘文件"
                    result.deleted -> "当前文件已被删除，编辑器草稿仍保留"
                    changedPath != null -> successMessage
                    else -> successMessage ?: state.statusMessage
                }
                state.copy(
                    directoryChildren = mapOf("" to result.rootChildren),
                    treeVersion = state.treeVersion + 1,
                    git = result.git,
                    editorText = result.diskText ?: state.editorText,
                    editorOriginal = result.diskText ?: state.editorOriginal,
                    editorDirty = if (result.diskText != null) false else state.editorDirty,
                    editorExternalConflict = result.conflict || state.editorExternalConflict && result.conflict,
                    selectedDiff = state.selectedPath?.let { path -> result.git.files.firstOrNull { it.path == path }?.diff },
                    loading = false,
                    statusMessage = message,
                )
            }
        }
    }

    fun commitAll(message: String) {
        val project = currentProject ?: return
        val projectGen = projectGeneration
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val hash = repository.commitAll(project, message)
                    hash to repository.changes(project)
                }
            }
            if (projectGen != projectGeneration) return@launch
            outcome.onSuccess { (hash, git) ->
                _state.update {
                    it.copy(
                        git = git,
                        selectedDiff = it.selectedPath?.let { path -> git.files.firstOrNull { change -> change.path == path }?.diff },
                        statusMessage = "已提交 $hash",
                    )
                }
            }.onFailure { error -> _state.update { it.copy(statusMessage = "提交失败：${error.message ?: "未知错误"}") } }
        }
    }

    // ── 文件管理操作：真实读写，所有路径经过 safeFile 越界检查 ───────────────────

    fun createFile(relativePath: String, openAfter: Boolean = true) = mutate("已新建文件 $relativePath") { project ->
        val target = repository.safeFile(project, relativePath)
        require(!target.exists()) { "目标已存在" }
        require(target.parentFile?.mkdirs() != false || target.parentFile?.isDirectory == true) { "无法创建父目录" }
        target.writeText("")
        if (openAfter) relativePath else null
    }

    fun createFolder(relativePath: String) = mutate("已新建文件夹 $relativePath") { project ->
        val target = repository.safeFile(project, relativePath)
        require(!target.exists()) { "目标已存在" }
        require(target.mkdirs() || target.isDirectory) { "无法创建文件夹" }
        null
    }

    fun renameEntry(from: String, to: String) = mutate("已重命名为 $to") { project ->
        val source = repository.safeFile(project, from)
        val target = repository.safeFile(project, to)
        require(source.exists()) { "源文件不存在" }
        require(!target.exists()) { "目标已存在" }
        target.parentFile?.mkdirs()
        runCatching { Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE) }
            .getOrElse { Files.move(source.toPath(), target.toPath()) }
    }

    fun copyEntry(from: String, to: String) = mutate("已复制为 $to") { project ->
        val source = repository.safeFile(project, from)
        val target = repository.safeFile(project, to)
        require(source.exists()) { "源文件不存在" }
        require(!target.exists()) { "目标已存在" }
        copyRecursively(source, target)
        Unit
    }

    fun moveEntry(from: String, to: String) = renameEntry(from, to)

    fun deleteEntry(relativePath: String) = mutate("已删除 $relativePath") { project ->
        val target = repository.safeFile(project, relativePath)
        require(target.path != repository.root(project).canonicalPath) { "不能删除工作区根目录" }
        require(target.exists()) { "文件不存在" }
        deleteRecursively(target)
        Unit
    }

    fun importFromUri(uri: Uri, name: String, context: Context) {
        val project = currentProject ?: return
        val projectGen = projectGeneration
        val safeName = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "导入文件" }
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val target = repository.safeFile(project, safeName)
                    if (target.exists()) error("工作区根目录已有同名文件：$safeName")
                    val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
                    input.use { stream -> target.outputStream().use { out -> stream.copyTo(out) } }
                    safeName
                }
            }
            if (projectGen != projectGeneration) return@launch
            outcome.onSuccess { path ->
                refreshInternal(null, "已导入 $path")
                openFile(path)
            }.onFailure { error -> _state.update { it.copy(statusMessage = "导入失败：${error.message ?: "读取错误"}") } }
        }
    }

    private fun mutate(success: String, block: (Project) -> Any?): Boolean {
        val project = currentProject ?: return false
        val projectGen = projectGeneration
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    block(project)
                    Unit to repository.changes(project)
                }
            }
            if (projectGen != projectGeneration) return@launch
            outcome.onSuccess { (_, git) ->
                _state.update { it.copy(git = git, statusMessage = success, selectedDiff = it.selectedPath?.let { path -> git.files.firstOrNull { change -> change.path == path }?.diff }) }
            }.onFailure { error -> _state.update { it.copy(statusMessage = "操作失败：${error.message ?: "未知错误"}") } }
            refreshInternal(null, null)
        }
        return true
    }

    private fun copyRecursively(source: File, target: File) {
        if (Files.isSymbolicLink(source.toPath())) error("不复制符号链接")
        if (source.isDirectory) {
            target.mkdirs()
            source.listFiles()?.forEach { child -> copyRecursively(child, File(target, child.name)) }
        } else {
            target.parentFile?.mkdirs()
            Files.copy(source.toPath(), target.toPath())
        }
    }

    private fun deleteRecursively(target: File) {
        if (Files.isSymbolicLink(target.toPath())) { target.delete(); return }
        if (target.isDirectory) target.listFiles()?.forEach { deleteRecursively(it) }
        if (!target.delete()) error("无法删除 ${target.name}")
    }

    fun clearStatus() = _state.update { it.copy(statusMessage = null) }

    data class FileInfo(
        val relativePath: String, val sizeBytes: Long, val lastModifiedMs: Long, val editable: Boolean, val isImage: Boolean,
    )

    suspend fun fileInfo(path: String): FileInfo? {
        val project = currentProject ?: return null
        return withContext(Dispatchers.IO) {
            val file = runCatching { repository.safeFile(project, path) }.getOrNull() ?: return@withContext null
            if (!file.isFile || file.length() < 0) return@withContext null
            val ext = file.extension.lowercase()
            FileInfo(path, file.length(), file.lastModified(), repository.isTextPath(path), ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp"))
        }
    }

    suspend fun readBytes(path: String, maxBytes: Long = 16L * 1024 * 1024): ByteArray? {
        val project = currentProject ?: return null
        if (path.startsWith("http://") || path.startsWith("https://") || path.startsWith("data:")) return null
        return withContext(Dispatchers.IO) {
            var relative = path.trim().trim('<', '>', '"', '\'')
            val guest = project.guestPath?.trimEnd('/')
            if (guest != null && relative.startsWith("$guest/")) relative = relative.removePrefix("$guest/")
            else if (relative.startsWith("/root/workspace/")) relative = relative.removePrefix("/root/workspace/")
            else if (relative.startsWith("/")) return@withContext null
            relative = relative.removePrefix("./").trimStart('/')
            val file = runCatching { repository.safeFile(project, relative) }.getOrNull() ?: return@withContext null
            if (!file.isFile || file.length() > maxBytes) return@withContext null
            runCatching { file.readBytes() }.getOrNull()
        }
    }

    private data class EditorSnapshot(val editable: Boolean, val text: String, val hash: String?, val diff: FileDiff?, val git: GitChangeSet, val error: String?)
    private data class SaveResult(
        val git: GitChangeSet? = null, val diff: FileDiff? = null,
        val newHash: String? = null, val conflict: Boolean = false, val message: String = "",
    )
    private data class RefreshResult(
        val rootChildren: List<WorkspaceFile>, val git: GitChangeSet, val diskText: String?, val diskHash: String?,
        val conflict: Boolean, val deleted: Boolean, val selected: String?,
    )
}
