package com.deskone.state

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.deskone.BuildConfig
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceFile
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

data class OfficeUiState(
    val projectId: String = "",
    val files: List<WorkspaceFile> = emptyList(),
    val selectedPath: String? = null,
    val document: OfficeDocument? = null,
    val loading: Boolean = false,
    val statusMessage: String? = null,
)

/** Office/文档工作台状态：自动跟随工作区变化，选择与解析带代次标记，旧请求不能覆盖新工作区。 */
class OfficeController(
    private val context: Context,
    private val repository: WorkspaceRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(OfficeUiState())
    val state: StateFlow<OfficeUiState> = _state.asStateFlow()
    private var currentProject: Project? = null
    private var listGeneration = 0L
    private var documentGeneration = 0L
    private var listJob: Job? = null
    private var documentJob: Job? = null

    fun setProject(project: Project) {
        currentProject = project
        listGeneration++
        documentGeneration++
        listJob?.cancel()
        documentJob?.cancel()
        _state.value = OfficeUiState(projectId = project.id, loading = true)
        launchList(project, projectId = project.id, preferred = null, generation = ++listGeneration)
    }

    fun refresh(selectPath: String? = null) {
        val project = currentProject ?: return
        val requested = selectPath ?: _state.value.selectedPath
        if (selectPath != null) selectFile(selectPath)
        launchList(project, projectId = project.id, preferred = requested, generation = ++listGeneration, reloadSelected = selectPath == null)
    }

    private fun launchList(project: Project, projectId: String, preferred: String?, generation: Long, reloadSelected: Boolean = true) {
        listJob?.cancel()
        listJob = scope.launch {
            val files = withContext(Dispatchers.IO) { officeFiles(project) }
            if (currentProject?.id != projectId || generation != listGeneration) return@launch
            _state.update { it.copy(projectId = projectId, files = files) }
            val path = preferred?.takeIf { selected -> files.any { it.relativePath == selected } } ?: files.firstOrNull()?.relativePath
            if (path != null) {
                if (reloadSelected || preferred == null) selectFile(path)
                if (preferred != null && files.none { it.relativePath == preferred }) {
                    _state.update {
                        it.copy(
                            loading = false,
                            selectedPath = preferred,
                            document = OfficeDocument.Unsupported(preferred.substringAfterLast('/'), "文件已移动、删除或当前工作区不可用"),
                        )
                    }
                }
            } else {
                documentGeneration++
                documentJob?.cancel()
                _state.update { it.copy(loading = false, selectedPath = null, document = null, statusMessage = null) }
            }
        }
    }

    fun selectFile(path: String) {
        val project = currentProject ?: return
        val projectId = project.id
        val generation = ++documentGeneration
        documentJob?.cancel()
        _state.update { it.copy(selectedPath = path, document = null, loading = true, statusMessage = null) }
        documentJob = scope.launch {
            val document = withContext(Dispatchers.IO) { repository.officeDocument(project, path) }
            if (currentProject?.id != projectId || generation != documentGeneration) return@launch
            _state.update { if (it.selectedPath == path) it.copy(document = document, loading = false) else it }
        }
    }

    fun cancelLoading() {
        documentJob?.cancel()
        documentGeneration++
        _state.update {
            it.copy(loading = false, statusMessage = "已取消解析", document = it.document ?: OfficeDocument.Unsupported(it.selectedPath?.substringAfterLast('/').orEmpty(), "已取消加载"))
        }
    }

    /** 从聊天文件卡片打开：立即选中并解析，同时刷新文档列表。 */
    fun openPath(path: String) {
        val project = currentProject ?: return
        selectFile(path)
        launchList(project, project.id, preferred = path, generation = ++listGeneration, reloadSelected = false)
    }

    fun openInAdjacentWindow() {
        val project = currentProject ?: return
        val path = _state.value.selectedPath ?: run {
            _state.update { it.copy(statusMessage = "请先选择要精修的文件") }
            return
        }
        val file = runCatching { repository.safeFile(project, path) }.getOrNull()
        if (file == null || !file.isFile) {
            _state.update { it.copy(statusMessage = "文件已移动、删除或当前工作区不可用") }
            return
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
        }.getOrElse { error ->
            _state.update { it.copy(statusMessage = "无法授权外部应用读取 ${file.name}：${error.message ?: "路径未配置"}") }
            return
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeTypeFor(path))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        if (intent.resolveActivity(context.packageManager) == null) {
            _state.update { it.copy(statusMessage = "未找到可打开 ${file.name} 的应用（可安装 WPS / Collabora）") }
            return
        }
        runCatching { context.startActivity(intent) }
            .onSuccess { _state.update { it.copy(statusMessage = "已通过系统分屏 Intent 打开 ${file.name}") } }
            .onFailure { error -> _state.update { it.copy(statusMessage = "打开失败：${error.message}") } }
    }

    fun clearStatus() { _state.update { it.copy(statusMessage = null) } }

    /** 从消息文件卡片分享时复用同一个 FileProvider 授权，不把文件上传到第三方。 */
    fun shareFile(path: String) {
        val project = currentProject ?: return
        val file = runCatching { repository.safeFile(project, path) }.getOrNull()
        if (file == null || !file.isFile) {
            _state.update { it.copy(statusMessage = "文件已移动、删除或当前工作区不可用") }
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).setType(mimeTypeFor(path)).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val chooser = Intent.createChooser(send, "分享 ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }.onFailure { error -> _state.update { it.copy(statusMessage = "分享失败：${error.message ?: "无法打开分享面板"}") } }
    }

    /** 通过系统文档选择器另存为；只有用户选定目标并写入成功才报告成功。 */
    fun exportFile(path: String, target: Uri) {
        val project = currentProject ?: return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = repository.safeFile(project, path)
                    if (!file.isFile) error("文件不存在")
                    val output = context.contentResolver.openOutputStream(target, "w") ?: error("无法写入所选位置")
                    output.use { out -> file.inputStream().use { input -> input.copyTo(out) } }
                    file.name
                }
            }
            _state.update {
                it.copy(statusMessage = result.fold({ name -> "已另存为 $name" }, { error -> "另存失败：${error.message ?: "无法写入"}" }))
            }
        }
    }

    fun absoluteFile(path: String): File? {
        val project = currentProject ?: return null
        return runCatching { repository.safeFile(project, path) }.getOrNull()
    }

    private fun officeFiles(project: Project): List<WorkspaceFile> =
        repository.listFiles(project).filter { !it.isDirectory && it.relativePath.substringAfterLast('.', "").lowercase() in OFFICE_EXTENSIONS }

    private fun mimeTypeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"
        "txt", "log" -> "text/plain"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xls" -> "application/vnd.ms-excel"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "doc" -> "application/msword"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "*/*"
    }

    private companion object {
        val OFFICE_EXTENSIONS = setOf(
            "md", "markdown", "txt", "log", "csv", "tsv", "xlsx", "docx", "pptx", "pdf",
            "doc", "xls", "ppt", "png", "jpg", "jpeg", "webp", "gif", "bmp", "json", "xml", "kt", "py", "js", "ts",
        )
    }
}
