package com.mio.state

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mio.core.model.FileDiff
import com.mio.core.model.GitChangeSet
import com.mio.core.model.Project
import com.mio.core.model.WorkspaceFile
import com.mio.core.model.WorkspaceUiState
import com.mio.data.workspace.WorkspaceRepository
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
    private val workbench: WorkspaceWorkbenchController?,
) {
    private val _state = MutableStateFlow(WorkspaceUiState())
    val state: StateFlow<WorkspaceUiState> = _state.asStateFlow()
    private var currentProject: Project? = null
    private var projectGeneration = 0L
    private var documentGeneration = 0L
    private var loadedProjectId: String? = null
    private val editors = mutableMapOf<String, EditorTabs>()
    private val tabs get() = tabsFor(_state.value.projectId)

    private fun tabsFor(projectId: String): EditorTabs = editors.getOrPut(projectId) {
        val saved = workbench?.stateOf(projectId)?.editor ?: return@getOrPut EditorTabs()
        EditorTabs.restored(saved.openPaths, saved.selectedPath)
    }

    /** 把当前工作区的打开页签与当前文件写回工作台记忆；未保存草稿仍只在本进程的 EditorTabs 中保留。 */
    private fun persistEditorMemory(projectId: String, openPaths: List<String>, selectedPath: String?) {
        if (projectId.isBlank()) return
        workbench?.rememberEditor(projectId, openPaths, selectedPath)
    }

    /** 全部工作区里尚未落盘的编辑。 */
    internal fun unsavedDrafts(): List<com.mio.state.exit.EditorDraft> = editors.flatMap { (project, tabs) ->
        tabs.dirtyPaths.mapNotNull { path ->
            tabs.draft(path)?.let { com.mio.state.exit.EditorDraft(project, path, it.text, it.original, it.hash) }
        }
    }

    internal fun restoreDrafts(drafts: List<com.mio.state.exit.EditorDraft>) = drafts.forEach {
        tabsFor(it.project).restoreDraft(it.path, EditorTabs.Draft(it.text, it.original, it.hash))
    }

    /** 保存全部工作区的编辑；磁盘已变动或写入失败的文件保持草稿并返回路径。 */
    internal suspend fun saveAllDrafts(): List<String> {
        val failed = ArrayList<String>()
        for (draft in unsavedDrafts()) {
            val project = repository.projects.find { it.id == draft.project }
            val hash = if (project == null || (draft.project to draft.path) in saves) null else withContext(Dispatchers.IO) {
                runCatching {
                    val file = repository.safeFile(project, draft.path)
                    check(file.isFile && repository.sha256(file) == draft.hash)
                    repository.writeText(project, draft.path, draft.text)
                    repository.sha256(file)
                }.getOrNull()
            }
            if (hash == null) { failed += draft.path; continue }
            val tabs = tabsFor(draft.project)
            val latest = tabs.draft(draft.path)?.text ?: draft.text
            tabs.edit(draft.path, latest, draft.text, hash)
            if (currentProject?.id != draft.project) continue
            _state.update { it.copy(dirtyPaths = tabs.dirtyPaths) }
            if (_state.value.selectedPath == draft.path) {
                lastDiskHash = hash
                _state.update { it.copy(editorOriginal = draft.text, editorDirty = it.editorText != draft.text) }
            }
        }
        return failed
    }

    private val saves = mutableSetOf<Pair<String, String>>()
    private var lastDiskHash: String? = null
    private var fileJob: Job? = null
    private var directoryRequests = HashMap<String, Long>()
    private var directoryGeneration = 0L

    fun currentProject(): Project? = currentProject

    fun setProject(project: Project) {
        if (currentProject?.id == project.id && currentProject?.guestPath == project.guestPath && (loadedProjectId == project.id || _state.value.loading)) {
            currentProject = project
            _state.update { it.copy(projectName = project.name) }
            workbench?.selectWorkspace(project.id)
            return
        }
        val previousId = _state.value.projectId
        if (previousId.isNotBlank() && previousId != project.id) {
            persistEditorMemory(previousId, tabs.openPaths, _state.value.selectedPath ?: tabs.current)
        }
        workbench?.selectWorkspace(project.id)
        currentProject = project
        loadedProjectId = null
        refreshedSync = 0L
        val generation = ++projectGeneration
        documentGeneration++
        fileJob?.cancel()
        directoryRequests.clear()
        val initialTree = ++directoryGeneration
        lastDiskHash = null
        _state.value = WorkspaceUiState(projectId = project.id, projectName = project.name, loading = true)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rows = repository.listChildren(project)
                    rows to repository.root(project).absolutePath
                }
            }
            if (generation != projectGeneration || currentProject?.id != project.id) return@launch
            if (initialTree != directoryGeneration) return@launch
            val loaded = result.getOrElse { error ->
                loadedProjectId = null
                _state.update { it.copy(loading = false, treeError = error.message ?: "读取目录失败") }
                return@launch
            }
            loadedProjectId = project.id
            _state.update { it.copy(
                projectId = project.id,
                projectName = project.name,
                rootPath = loaded.second,
                directoryChildren = it.directoryChildren + ("" to loaded.first),
                loading = false,
            ) }
            if (_state.value.selectedPath == null) tabs.current?.let(::openFile)
            val before = _state.value.git
            val git = withContext(Dispatchers.IO) { runCatching { repository.changes(project) }.getOrNull() }
            if (git != null && generation == projectGeneration && initialTree == directoryGeneration) {
                _state.update { if (it.git === before) it.copy(git = git) else it }
            }
        }
    }

    private var refreshedSync = 0L

    fun refreshAfterSync(projectId: String, timestamp: Long) {
        if (currentProject?.id != projectId || timestamp <= refreshedSync) return
        refreshedSync = timestamp
        refresh()
    }

    /** 展开目录时才读取单层；大目录不会在启动时被递归扫描。 */
    fun loadDirectory(relativeDir: String) {
        val project = currentProject ?: return
        val projectGen = projectGeneration
        val dirGen = directoryGeneration
        // 同一轮只加载一次。刷新期间继续展示上一轮子树，等新结果就绪后按目录替换。
        if (relativeDir.isEmpty()) return
        if (directoryRequests[relativeDir] == dirGen) return
        directoryRequests[relativeDir] = dirGen
        scope.launch {
            val children = withContext(Dispatchers.IO) {
                runCatching { repository.listChildren(project, relativeDir) }
            }
            if (projectGen != projectGeneration || dirGen != directoryGeneration || currentProject?.id != project.id) return@launch
            children.onSuccess { rows ->
                _state.update { it.copy(directoryChildren = it.directoryChildren.refreshBranch(relativeDir, rows)) }
            }.onFailure { error ->
                directoryRequests.remove(relativeDir)
                _state.update { it.copy(statusMessage = error.message ?: "读取子目录失败") }
            }
        }
    }

    internal fun folder(project: Project) = repository.root(project)

    internal fun reviewFor(project: Project) =
        com.mio.data.workspace.ChangeReview(repository.root(project))

    suspend fun pathsForPicker(project: Project): List<String> = withContext(Dispatchers.IO) {
        repository.listFiles(project).filterNot { it.isDirectory }.map { it.relativePath }
    }

    fun moveTab(path: String, index: Int) {
        tabs.move(path, index)
        _state.update { it.copy(openPaths = tabs.openPaths) }
        persistEditorMemory(_state.value.projectId, tabs.openPaths, tabs.current)
    }

    fun openFile(path: String) = loadEditor(path, null)

    internal fun previewRevert(path: String, expected: String, replacement: String) =
        loadEditor(path, expected to replacement)

    private fun loadEditor(path: String, preview: Pair<String, String>?) {
        val project = currentProject ?: return
        val projectId = project.id
        val projectGen = projectGeneration
        val generation = ++documentGeneration
        fileJob?.cancel()
        tabs.open(path)
        persistEditorMemory(projectId, tabs.openPaths, path)
        // 读取期间保留旧文件完整快照，目标路径和正文就绪后一次发布。
        fileJob = scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                runCatching {
                    val file = repository.safeFile(project, path)
                    val decoded = if (file.isFile && file.length() <= 2_000_000L) {
                        com.mio.data.workspace.WorkspaceScanner.decodeText(file.readBytes())
                    } else null
                    val editable = decoded != null
                    val text = decoded.orEmpty()
                    val hash = if (editable) repository.sha256(file) else null
                    val git = repository.changes(project)
                    EditorSnapshot(editable, text, hash, git.files.firstOrNull { it.path == path }?.diff, git, when {
                        !file.isFile -> "文件不存在或无法读取"
                        file.length() > 2_000_000L -> "文件超过 2 MB，无法在轻量编辑器中打开"
                        else -> null
                    })
                }.getOrElse { error ->
                    val git = runCatching { repository.changes(project) }.getOrElse { GitChangeSet() }
                    EditorSnapshot(false, "", null, null, git, "无法打开文件：${error.message ?: "读取失败"}")
                }
            }
            if (projectGen != projectGeneration || currentProject?.id != projectId || generation != documentGeneration || tabs.current != path) return@launch
            val draft = tabs.draft(path)
            val canPreview = preview != null && draft == null && snapshot.editable && snapshot.text == preview.first
            lastDiskHash = draft?.hash ?: snapshot.hash
            _state.update {
                it.copy(
                    selectedPath = path, openPaths = tabs.openPaths,
                    editorText = draft?.text ?: snapshot.text,
                    editorOriginal = draft?.original ?: snapshot.text,
                    editorEditable = snapshot.editable || draft != null,
                    editorDirty = draft != null,
                    dirtyPaths = tabs.dirtyPaths,
                    editorExternalConflict = draft != null && draft.hash != snapshot.hash,
                    selectedDiff = snapshot.diff,
                    git = snapshot.git,
                    statusMessage = when {
                        canPreview -> "已生成撤销草稿，保存后才会写入磁盘"
                        preview != null -> "有未保存编辑或磁盘已变动，未生成撤销草稿"
                        else -> snapshot.error
                    },
                )
            }
            if (canPreview) onEditorChange(checkNotNull(preview).second)
        }
    }

    fun closeFile(path: String) {
        if ((_state.value.projectId to path) in saves) return
        val active = tabs.current == path
        if (!tabs.close(path)) {
            _state.update { it.copy(statusMessage = "请先保存未提交的编辑") }
            return
        }
        _state.update { it.copy(openPaths = tabs.openPaths) }
        persistEditorMemory(_state.value.projectId, tabs.openPaths, tabs.current)
        if (!active && path != _state.value.selectedPath) return
        tabs.current?.let { openFile(it); return }
        documentGeneration++
        fileJob?.cancel()
        lastDiskHash = null
        _state.update { it.copy(
            selectedPath = null, editorText = "", editorOriginal = "", selectedDiff = null,
            editorDirty = false, editorExternalConflict = false, editorEditable = false,
        ) }
    }

    fun onEditorChange(text: String) {
        val state = _state.value
        if (!state.editorEditable) return
        tabs.edit(state.selectedPath ?: return, text, state.editorOriginal, lastDiskHash ?: return)
        _state.update { it.copy(editorText = text, editorDirty = text != it.editorOriginal, dirtyPaths = tabs.dirtyPaths) }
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
        val expectedHash = lastDiskHash ?: return
        val editor = tabs
        val saveKey = projectId to path
        if (!saves.add(saveKey)) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = repository.safeFile(project, path)
                    if (!file.isFile) return@runCatching SaveResult(conflict = true, message = "文件已被删除，未写入")
                    val currentHash = repository.sha256(file)
                    if (currentHash != expectedHash) {
                        return@runCatching SaveResult(conflict = true, message = "文件已被外部修改，未覆盖磁盘内容；请先重新加载或另存")
                    }
                    repository.writeText(project, path, snapshot.editorText)
                    val newHash = repository.sha256(file)
                    val git = runCatching { repository.changes(project) }.getOrNull()
                    SaveResult(
                        git = git, diff = git?.files?.firstOrNull { it.path == path }?.diff,
                        newHash = newHash, message = "已保存 $path",
                    )
                }.getOrElse { error -> SaveResult(conflict = false, message = "保存失败：${error.message ?: "写入错误"}") }
            }
            saves.remove(saveKey)
            val active = currentProject?.id == projectId && _state.value.selectedPath == path
            if (result.newHash == null) {
                if (active) _state.update { it.copy(editorExternalConflict = result.conflict, statusMessage = result.message) }
                return@launch
            }
            val text = if (active && _state.value.editorEditable) _state.value.editorText
                else editor.draft(path)?.text ?: snapshot.editorOriginal
            editor.edit(path, text, snapshot.editorText, result.newHash)
            if (currentProject?.id == projectId) _state.update { it.copy(dirtyPaths = editor.dirtyPaths) }
            if (!active) return@launch
            if (projectGen != projectGeneration || !_state.value.editorEditable) {
                openFile(path)
                return@launch
            }
            lastDiskHash = result.newHash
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
        if ((_state.value.projectId to path) in saves) return
        tabs.discard(path)
        openFile(path)
    }

    fun refresh(markMessage: Boolean = false) {
        if (_state.value.treeError != null || _state.value.loading && loadedProjectId != currentProject?.id) {
            loadedProjectId = null
            _state.update { it.copy(loading = false) }
            currentProject?.let(::setProject)
            return
        }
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
        val documentGen = documentGeneration
        val before = _state.value
        val baseline = lastDiskHash
        val refreshGen = ++directoryGeneration
        directoryRequests.clear()
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val rootChildren = repository.listChildren(project)
                    val git = runCatching { repository.changes(project) }.getOrElse { GitChangeSet() }
                    val selected = before.selectedPath
                    var diskText: String? = null
                    var diskHash: String? = null
                    var conflict = false
                    var deleted = false
                    if (selected != null && baseline != null) {
                        val file = runCatching { repository.safeFile(project, selected) }.getOrNull()
                        if (file != null && file.isFile) {
                            diskHash = runCatching { repository.sha256(file) }.getOrNull()
                            if (diskHash != baseline) {
                                if (!before.editorDirty) diskText = runCatching { repository.readText(project, selected) }.getOrNull()
                                else conflict = true
                            }
                        } else if (file != null && !file.isFile) deleted = true
                    }
                    RefreshResult(rootChildren, git, diskText, diskHash, conflict, deleted, selected)
                }
            }
            if (projectGen != projectGeneration || refreshGen != directoryGeneration || currentProject?.id != projectId) return@launch
            val result = outcome.getOrElse { error ->
                _state.update { it.copy(loading = false, statusMessage = error.message ?: "读取目录失败") }
                return@launch
            }
            if (documentGeneration != documentGen || lastDiskHash != baseline || _state.value.editorText != before.editorText) {
                _state.update { it.copy(directoryChildren = it.directoryChildren.refreshBranch("", result.rootChildren), treeVersion = it.treeVersion + 1, git = result.git) }
                return@launch
            }
            if (result.diskText != null) lastDiskHash = result.diskHash
            _state.update { state ->
                val message = when {
                    result.conflict -> "检测到外部修改，已保留编辑器中的未保存内容，未覆盖磁盘文件"
                    result.deleted -> "当前文件已被删除，编辑器草稿仍保留"
                    changedPath != null -> successMessage
                    else -> successMessage ?: state.statusMessage
                }
                state.copy(
                    directoryChildren = state.directoryChildren.refreshBranch("", result.rootChildren),
                    treeVersion = state.treeVersion + 1,
                    git = result.git,
                    editorText = result.diskText ?: state.editorText,
                    editorOriginal = result.diskText ?: state.editorOriginal,
                    editorDirty = if (result.diskText != null) false else state.editorDirty,
                    editorExternalConflict = result.conflict || result.deleted,
                    selectedDiff = state.selectedPath?.let { path -> result.git.files.firstOrNull { it.path == path }?.diff },
                    loading = false,
                    statusMessage = message,
                )
            }
        }
    }

    fun commitAll(message: String, stagedOnly: Boolean = false) {
        val project = currentProject ?: return
        val projectGen = projectGeneration
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val hash = repository.commitAll(project, message, stagedOnly)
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

    suspend fun createEntry(path: String, folder: Boolean) {
        val project = currentProject ?: error("工作区尚未就绪")
        val generation = projectGeneration
        withContext(Dispatchers.IO) {
            val target = repository.safeFile(project, path)
            require(!target.exists()) { "同名文件或文件夹已存在" }
            val parent = target.parentFile ?: error("父目录不存在")
            check(parent.isDirectory || parent.mkdirs()) { "无法创建父目录" }
            check(if (folder) target.mkdir() else target.createNewFile()) { "无法创建，请检查名称和目录权限" }
        }
        if (generation != projectGeneration) return
        if (!folder) openFile(path)
        refresh()
        _state.update { it.copy(statusMessage = "已新建 $path") }
    }

    fun renameEntry(from: String, to: String) = mutate("已重命名为 $to") { project ->
        val source = repository.safeFile(project, from)
        val target = repository.safeFile(project, to)
        require(source.exists()) { "源文件不存在" }
        require(!target.exists()) { "目标已存在" }
        require(!target.toPath().startsWith(source.toPath())) { "不能移动到自身目录" }
        target.parentFile?.mkdirs()
        runCatching { Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE) }
            .getOrElse { Files.move(source.toPath(), target.toPath()) }
    }

    fun copyEntry(from: String, to: String) = mutate("已复制为 $to") { project ->
        val source = repository.safeFile(project, from)
        val target = repository.safeFile(project, to)
        require(source.exists()) { "源文件不存在" }
        require(!target.exists()) { "目标已存在" }
        require(!target.toPath().startsWith(source.toPath())) { "不能复制到自身目录" }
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
