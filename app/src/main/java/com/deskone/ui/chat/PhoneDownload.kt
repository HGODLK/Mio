package com.deskone.ui.chat

import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.deskone.AppGraph
import com.deskone.BuildConfig
import com.deskone.data.workspace.OfficeFileTypes
import com.deskone.engine.runtime.PhoneStorage
import com.deskone.state.FeatureSettingsController
import com.deskone.state.WorkspaceController
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只接收主存储下载目录中的文件，绝对路径不交给工作区解析。 */
internal object PhoneDownload {
    private val prefix = Regex("""^/(?:sdcard|storage/emulated/[0-9]+|storage/self/primary|root/手机存储)/Download/""")

    fun relative(path: String, root: String? = null): String? {
        val match = prefix.find(path) ?: return null
        if (path.startsWith("/storage/emulated/") && !path.startsWith("${root ?: PhoneStorage.hostRoot()}/")) return null
        val name = path.removePrefix(match.value)
        return name.takeUnless { it.split('/').any { part -> part.isBlank() || part == "." || part == ".." } }
    }

    fun resolve(path: String, root: File): File? {
        val name = relative(path, root.path) ?: return null
        val base = File(root.canonicalFile, "Download")
        val file = File(base, name).canonicalFile
        return file.takeIf { it.path.startsWith(base.path + File.separator) && it.isFile && it.canRead() }
    }

    suspend fun info(path: String, features: FeatureSettingsController) = withContext(Dispatchers.IO) {
        find(path, features)?.let {
            WorkspaceController.FileInfo(path, it.length(), it.lastModified(), editable = false, isImage = false)
        }
    }

    private suspend fun find(path: String, features: FeatureSettingsController): File? = withContext(Dispatchers.IO) {
        if (!features.fullAccessActive()) return@withContext null
        runCatching { resolve(path, File(PhoneStorage.hostRoot())) }.getOrNull()
    }

    suspend fun open(context: android.content.Context, graph: AppGraph, path: String) {
        val file = find(path, graph.features)
        val failure = when {
            !graph.features.fullAccessActive() -> "请先开启全盘读取并授予所有文件访问权限"
            file == null -> "下载文件不存在或无法读取"
            else -> {
                runCatching {
                    val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
                    context.startActivity(Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, OfficeFileTypes.mimeTypeOf(path))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onSuccess { return }
                "无法打开文件，请检查是否安装了对应应用"
            }
        }
        Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
    }
}
