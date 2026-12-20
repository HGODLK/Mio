package com.mio.data.workspace

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.mio.core.model.Project
import com.mio.core.model.WorkspaceStorageKind
import com.mio.core.storage.AppPreferences
import com.mio.data.storage.DevicePathPolicy
import com.mio.engine.runtime.PhoneStorage
import java.io.File

/** 只接受系统外部存储提供方的真实卷；云盘和其他提供方继续通过 SAF 同步。 */
internal fun volumeDirectory(treeId: String, primary: String, volumes: Map<String, String> = emptyMap()): String? {
    if (':' !in treeId) return null
    val volume = treeId.substringBefore(':')
    val root = when {
        volume == "primary" -> primary
        // MuMu 的 /storage/卷号 是不可读占位路径，真实共享目录位于 /mnt/shared。
        volume.equals("41217664-9172-527a-b3d5-edabb50a7d69", true) &&
            volumes[volume.lowercase()] in listOf(null, "/storage/$volume") -> DevicePathPolicy.MUMU_ROOT
        volume.lowercase() in volumes -> volumes.getValue(volume.lowercase())
        volume.matches(Regex("[A-Fa-f0-9]{4}-[A-Fa-f0-9]{4}")) -> "/storage/$volume"
        else -> return null
    }
    val suffix = treeId.substringAfter(':')
    if (suffix.startsWith('/') || suffix.split('/').any { it == ".." || it == "." }) return null
    return File(root, suffix).invariantSeparatorsPath.takeUnless(DevicePathPolicy::isRestricted)
}

internal fun directAllowed(context: Context): Boolean =
    PhoneStorage.supportsFullRead(android.os.Build.VERSION.SDK_INT) &&
        PhoneStorage.shouldBind(AppPreferences(context).agentFileAccessMode, PhoneStorage.isGranted(context))

internal fun workspaceGranted(context: Context) =
    PhoneStorage.supportsFullRead(android.os.Build.VERSION.SDK_INT) && PhoneStorage.isGranted(context)

internal fun Project.directIfAccessible(enabled: Boolean, context: Context): Project {
    if (!enabled || storageKind != WorkspaceStorageKind.SAF_WORKING_COPY) return this
    val source = sourceTreeUri ?: return this
    val file = runCatching {
        val path = DeviceWorkspaceSource.decode(source) ?: run {
            val uri = Uri.parse(source)
            if (uri.authority != "com.android.externalstorage.documents") return this
            val volumes = if (android.os.Build.VERSION.SDK_INT >= 30) {
                context.getSystemService(android.os.storage.StorageManager::class.java).storageVolumes
                    .mapNotNull { volume ->
                        val directory = volume.directory ?: return@mapNotNull null
                        (volume.uuid ?: directory.name).lowercase() to directory.path
                    }.toMap()
            } else emptyMap()
            volumeDirectory(DocumentsContract.getTreeDocumentId(uri), PhoneStorage.hostRoot(), volumes) ?: return this
        }
        File(path).canonicalFile
    }.getOrNull() ?: return this
    if (!validWorkspacePath(file.path) ||
        !file.isDirectory || !file.canRead()) return this
    return copy(guestPath = file.path, relativePath = file.path, locationLabel = file.path,
        storageKind = WorkspaceStorageKind.DEVICE_DIRECT)
}
