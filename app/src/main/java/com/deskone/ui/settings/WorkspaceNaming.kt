package com.deskone.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.documentfile.provider.DocumentFile
import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLDecoder

internal const val UNNAMED_WORKSPACE_BASE = "未命名工作区"
internal const val WORKSPACE_NAME_MAX_LENGTH = 60

/** 新建工作区直接使用未命名默认名；重名时追加序号，保证本地工作区可立即创建。 */
internal fun nextUnnamedWorkspaceName(
    existingNames: Collection<String>,
    base: String = UNNAMED_WORKSPACE_BASE,
): String {
    val taken = existingNames.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val root = base.trim().ifEmpty { UNNAMED_WORKSPACE_BASE }
    if (root !in taken) return root
    var index = 2
    while ("$root $index" in taken) index++
    return "$root $index"
}

/** 外部目录/系统选择目录的自动名称：同名时自动追加序号。 */
internal fun uniqueWorkspaceName(
    desired: String,
    existingNames: Collection<String>,
    fallback: String = "外部工作区",
): String {
    val base = desired.trim().ifBlank { fallback }.take(WORKSPACE_NAME_MAX_LENGTH)
    val taken = existingNames.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    if (base !in taken) return base
    var index = 2
    while ("${base.take(WORKSPACE_NAME_MAX_LENGTH - 8)} $index".take(WORKSPACE_NAME_MAX_LENGTH) in taken) index++
    return "${base.take(WORKSPACE_NAME_MAX_LENGTH - 8)} $index".take(WORKSPACE_NAME_MAX_LENGTH)
}

/**
 * 工作区是否允许移除记录：默认工作区不可移除；还有未归档对话（含草稿）时不可移除，
 * 与 WorkspaceManagerController.remove 的限制保持一致。
 */
internal fun canRemoveWorkspace(project: Project, threads: List<ChatThread>): Boolean =
    project.storageKind != WorkspaceStorageKind.DEFAULT &&
        threads.none { it.projectId == project.id && !it.archived }

/**
 * 从 SAF tree URI 推断目录显示名（provider 查询失败时的兜底）。
 * 例：content://.../tree/primary%3ADocuments%2FProject -> Project。
 */
internal fun workspaceNameFromTreeUri(uri: String?): String? {
    if (uri.isNullOrBlank()) return null
    val decoded = runCatching { URLDecoder.decode(uri.replace("+", "%2B"), "UTF-8") }.getOrDefault(uri)
    val tree = decoded.substringAfter("/tree/", "")
    if (tree.isBlank()) return null
    val documentId = tree.substringBefore("/document/").trimEnd('/')
    val path = documentId.substringAfter(':', documentId).trim('/')
    val name = path.substringAfterLast('/').substringAfterLast(':').trim()
    return name.takeIf { it.isNotEmpty() }
}

/** 在已就绪的运行环境里直接创建一个未命名本地工作区。 */
internal fun createUnnamedLocalWorkspace(graph: AppGraph): Result<Project> = runCatching {
    val names = graph.threads.projects.value.map { it.name }
    graph.workspaceManager.addLocal(nextUnnamedWorkspaceName(names))
}

/**
 * 通过系统 SAF 选择文件夹并自动取名，成功后创建/选择外部工作区。
 * 返回触发系统选择器的回调，供侧栏内部页与工作区管理共用。
 */
@Composable
internal fun rememberWorkspaceSystemFolderPicker(
    graph: AppGraph,
    onAdded: (Project) -> Unit = {},
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        scope.launch {
            val providerName = withContext(Dispatchers.IO) {
                runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
            }
            val desired = providerName?.takeIf { it.isNotBlank() }
                ?: workspaceNameFromTreeUri(uri.toString())
                ?: "外部工作区"
            val existing = graph.threads.projects.value.map { it.name }
            val name = uniqueWorkspaceName(desired, existing)
            runCatching { graph.workspaceManager.addExternal(uri, name) }
                .onSuccess(onAdded)
                .onFailure { graph.shell.showToast("无法添加工作区：${it.message ?: "未知错误"}") }
        }
    }
    return { launcher.launch(null) }
}