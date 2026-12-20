package com.deskone.data.workspace

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.core.storage.AppPreferences
import com.deskone.data.storage.DevicePathPolicy
import com.deskone.engine.runtime.PhoneStorage
import java.io.File

/** 只接受系统外部存储提供方的真实卷；云盘和其他提供方继续通过 SAF 同步。 */
internal fun volumeDirectory(treeId: String, primary: String): String? {
    if (':' !in treeId) return null
    val volume = treeId.substringBefore(':')
    val root = when {
        volume == "primary" -> primary
        volume.matches(Regex("[A-Fa-f0-9]{4}-[A-Fa-f0-9]{4}")) -> "/storage/$volume"
        else -> return null
    }
    val suffix = treeId.substringAfter(':')
    if (suffix.startsWith('/') || suffix.split('/').any { it == ".." || it == "." }) return null
    return File(root, suffix).path.takeUnless(DevicePathPolicy::isRestricted)
}

internal fun directAllowed(context: Context): Boolean =
    PhoneStorage.supportsFullRead(android.os.Build.VERSION.SDK_INT) &&
        PhoneStorage.shouldBind(AppPreferences(context).agentFileAccessMode, PhoneStorage.isGranted(context))

internal fun Project.directIfAccessible(enabled: Boolean): Project {
    if (!enabled || storageKind != WorkspaceStorageKind.SAF_WORKING_COPY) return this
    val source = sourceTreeUri ?: return this
    val file = runCatching {
        val path = DeviceWorkspaceSource.decode(source) ?: run {
            val uri = Uri.parse(source)
            if (uri.authority != "com.android.externalstorage.documents") return this
            volumeDirectory(DocumentsContract.getTreeDocumentId(uri), PhoneStorage.hostRoot()) ?: return this
        }
        File(path).canonicalFile
    }.getOrNull() ?: return this
    if (!file.path.startsWith("/storage/") || DevicePathPolicy.isRestricted(file.path) ||
        !file.isDirectory || !file.canRead()) return this
    return copy(guestPath = file.path, relativePath = file.path, locationLabel = file.path,
        storageKind = WorkspaceStorageKind.DEVICE_DIRECT)
}
