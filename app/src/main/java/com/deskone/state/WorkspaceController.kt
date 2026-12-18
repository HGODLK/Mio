package com.deskone.state

import com.deskone.core.model.GitChangeSet
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceFile
import com.deskone.core.model.WorkspaceUiState
import com.deskone.data.workspace.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 代码 Tab 的工作区状态：文件树、编辑器、真实保存与 Git 变更刷新。 */
class WorkspaceController(
    private val repository: WorkspaceRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(WorkspaceUiState())
    val state: StateFlow<WorkspaceUiState> = _state.asStateFlow()
    private var currentProject: Project? = null

    fun currentProject(): Project? = currentProject

    fun setProject(project: Project) {
        currentProject = project
        _state.value = WorkspaceUiState(projectId = project.id, projectName = project.name, loading = true)
        scope.launch {
            val result = withContext(Dispatchers.IO) { loadData(project) }
            _state.value = WorkspaceUiState(
                projectId = project.id,
                projectName = project.name,
                rootPath = repository.root(project).absolutePath,
                files = result.first,
                git = result.second,
                loading = false,
            )
        }
    }

    fun openFile(path: String) {
        val project = currentProject ?: return
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val file = repository.safeFile(project, path)
                val editable = repository.isTextPath(path) && file.isFile && file.length() <= 2_000_000L
                val text = if (editable) runCatching { repository.readText(project, path) }.getOrDefault("") else ""
                val git = repository.changes(project)
                EditorSnapshot(editable, text, git.files.firstOrNull { it.path == path }?.diff, git)
            }
            _state.update {
                it.copy(
                    selectedPath = path,
                    editorText = snapshot.text,
                    editorOriginal = snapshot.text,
                    editorEditable = snapshot.editable,
                    editorDirty = false,
                    selectedDiff = snapshot.diff,
                    git = snapshot.git,
                    statusMessage = null,
                )
            }
        }
    }

    fun onEditorChange(text: String) {
        _state.update { it.copy(editorText = text, editorDirty = text != it.editorOriginal) }
    }

    fun saveEditor() {
        val project = currentProject ?: return
        val snapshot = _state.value
        val path = snapshot.selectedPath ?: return
        if (!snapshot.editorEditable) {
            _state.update { it.copy(statusMessage = "二进制文件请在 Office Tab 查看") }
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                repository.writeText(project, path, snapshot.editorText)
                val files = repository.listFiles(project)
                val git = repository.changes(project)
                SaveResult(files, git, git.files.firstOrNull { it.path == path }?.diff)
            }
            _state.update {
                it.copy(
                    files = result.files,
                    git = result.git,
                    selectedDiff = result.diff,
                    editorOriginal = snapshot.editorText,
                    editorDirty = false,
                    statusMessage = "已保存 $path",
                )
            }
        }
    }

    fun refresh(markMessage: Boolean = false) {
        val project = currentProject ?: return
        scope.launch {
            val result = withContext(Dispatchers.IO) { loadData(project) }
            _state.update {
                it.copy(
                    files = result.first,
                    git = result.second,
                    selectedDiff = it.selectedPath?.let { path -> result.second.files.firstOrNull { change -> change.path == path }?.diff },
                    loading = false,
                    statusMessage = if (markMessage) "Git 状态已刷新" else it.statusMessage,
                )
            }
        }
    }

    fun refreshAfterExternalChange(projectId: String, changedPath: String) {
        val project = currentProject ?: return
        if (project.id != projectId) return
        scope.launch {
            val current = _state.value
            val result = withContext(Dispatchers.IO) {
                val files = repository.listFiles(project)
                val git = repository.changes(project)
                val reloadEditor = current.selectedPath == changedPath && repository.isTextPath(changedPath)
                val text = if (reloadEditor) runCatching { repository.readText(project, changedPath) }.getOrDefault("") else current.editorText
                ExternalSnapshot(files, git, text, reloadEditor)
            }
            _state.update { state ->
                state.copy(
                    files = result.files,
                    git = result.git,
                    editorText = if (result.reloadEditor) result.text else state.editorText,
                    editorOriginal = if (result.reloadEditor) result.text else state.editorOriginal,
                    editorDirty = if (result.reloadEditor) false else state.editorDirty,
                    selectedDiff = state.selectedPath?.let { path -> result.git.files.firstOrNull { it.path == path }?.diff },
                    statusMessage = "工具已更新 $changedPath",
                )
            }
        }
    }

    fun commitAll(message: String) {
        val project = currentProject ?: return
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val hash = repository.commitAll(project, message)
                    Triple(hash, repository.listFiles(project), repository.changes(project))
                }
            }
            outcome.onSuccess { (hash, files, git) ->
                _state.update {
                    it.copy(
                        files = files,
                        git = git,
                        selectedDiff = it.selectedPath?.let { path -> git.files.firstOrNull { change -> change.path == path }?.diff },
                        statusMessage = "已提交 $hash",
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(statusMessage = "提交失败：${error.message ?: "未知错误"}") }
            }
        }
    }

    fun clearStatus() = _state.update { it.copy(statusMessage = null) }

    private fun loadData(project: Project): Pair<List<WorkspaceFile>, GitChangeSet> =
        repository.listFiles(project) to repository.changes(project)

    private data class EditorSnapshot(val editable: Boolean, val text: String, val diff: com.deskone.core.model.FileDiff?, val git: GitChangeSet)
    private data class SaveResult(val files: List<WorkspaceFile>, val git: GitChangeSet, val diff: com.deskone.core.model.FileDiff?)
    private data class ExternalSnapshot(val files: List<WorkspaceFile>, val git: GitChangeSet, val text: String, val reloadEditor: Boolean)
}