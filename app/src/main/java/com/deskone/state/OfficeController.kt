package com.deskone.state

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.deskone.BuildConfig
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceFile
import com.deskone.data.workspace.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class OfficeUiState(
    val files: List<WorkspaceFile> = emptyList(),
    val selectedPath: String? = null,
    val document: OfficeDocument? = null,
    val loading: Boolean = false,
    val statusMessage: String? = null,
)

/** Office Tab 预览与系统分屏 Intent。 */
class OfficeController(
    private val context: Context,
    private val repository: WorkspaceRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(OfficeUiState())
    val state: StateFlow<OfficeUiState> = _state.asStateFlow()
    private var currentProject: Project? = null

    fun setProject(project: Project) {
        currentProject = project
        scope.launch {
            val files = withContext(Dispatchers.IO) { officeFiles(project) }
            _state.value = OfficeUiState(files = files, loading = files.isNotEmpty())
            files.firstOrNull()?.let { selectFile(it.relativePath) }
        }
    }

    fun refresh(selectPath: String? = null) {
        val project = currentProject ?: return
        scope.launch {
            val files = withContext(Dispatchers.IO) { officeFiles(project) }
            _state.value = _state.value.copy(files = files)
            val path = selectPath ?: _state.value.selectedPath?.takeIf { existing -> files.any { it.relativePath == existing } } ?: files.firstOrNull()?.relativePath
            if (path != null) selectFile(path)
        }
    }

    fun selectFile(path: String) {
        val project = currentProject ?: return
        _state.value = _state.value.copy(selectedPath = path, loading = true, statusMessage = null)
        scope.launch {
            val document = withContext(Dispatchers.IO) { repository.officeDocument(project, path) }
            if (_state.value.selectedPath == path) {
                _state.value = _state.value.copy(document = document, loading = false)
            }
        }
    }

    fun openInAdjacentWindow() {
        val project = currentProject ?: return
        val path = _state.value.selectedPath ?: run {
            _state.value = _state.value.copy(statusMessage = "请先选择要精修的文件")
            return
        }
        val file = repository.safeFile(project, path)
        if (!file.isFile) {
            _state.value = _state.value.copy(statusMessage = "文件不存在")
            return
        }
        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        if (intent.resolveActivity(context.packageManager) == null) {
            _state.value = _state.value.copy(statusMessage = "未找到可打开 ${file.name} 的应用（可安装 WPS / Collabora）")
            return
        }
        runCatching { context.startActivity(intent) }
            .onSuccess { _state.value = _state.value.copy(statusMessage = "已通过系统分屏 Intent 打开 ${file.name}") }
            .onFailure { _state.value = _state.value.copy(statusMessage = "打开失败：${it.message}") }
    }

    fun clearStatus() { _state.value = _state.value.copy(statusMessage = null) }

    private fun officeFiles(project: Project): List<WorkspaceFile> =
        repository.listFiles(project).filter { it.relativePath.substringAfterLast('.', "").lowercase() in OFFICE_EXTENSIONS }

    private fun mimeType(file: File): String = when (file.extension.lowercase()) {
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> "*/*"
    }

    private companion object {
        val OFFICE_EXTENSIONS = setOf("md", "markdown", "csv", "xlsx", "docx")
    }
}