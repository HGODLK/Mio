package com.mio.data.storage

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** 设备存储读取/创建失败时的可读错误。 */
class DeviceStorageException(message: String) : Exception(message)

/**
 * 设备共享存储目录仓库：入口探测、单层目录读取与新建文件夹。
 * 所有文件 IO 都切到 IO 调度器并在枚举循环中检查协程取消；Composable 不在组合期直接访问文件系统。
 * 平台边界：只浏览内部共享存储卷与可探测到的 SD 卡卷；跳过卷根下的 Android/data 与 Android/obb。
 */
class DeviceDirectoryRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val app = context.applicationContext

    /** 探测内部存储、下载、文档、图片、视频与 SD 卡（存在时）；不存在或不可读的入口会被过滤并去重。 */
    @Suppress("DEPRECATION")
    suspend fun locations(): List<DeviceLocation> = withIo {
        currentCoroutineContext().ensureActive()
        val internal = internalRoot() ?: throw DeviceStorageException("无法访问内部共享存储")
        val candidates = ArrayList<DeviceLocationCandidate>()
        candidates += probe(DeviceRootKind.INTERNAL, "内部存储", internal, internal)
        fun addPublic(kind: DeviceRootKind, label: String, type: String) {
            val raw = runCatching { Environment.getExternalStoragePublicDirectory(type).absolutePath }.getOrNull() ?: return
            val canonical = runCatching { File(raw).canonicalPath }.getOrNull() ?: raw
            val path = DevicePathPolicy.normalize(canonical)
            // 公共目录必须位于内部共享存储卷内，否则不纳入入口，避免越界浏览。
            if (!DevicePathPolicy.isWithin(internal, path)) return
            candidates += probe(kind, label, path, internal)
        }
        addPublic(DeviceRootKind.DOWNLOADS, "下载", Environment.DIRECTORY_DOWNLOADS)
        addPublic(DeviceRootKind.DOCUMENTS, "文档", Environment.DIRECTORY_DOCUMENTS)
        addPublic(DeviceRootKind.PICTURES, "图片", Environment.DIRECTORY_PICTURES)
        addPublic(DeviceRootKind.MOVIES, "视频", Environment.DIRECTORY_MOVIES)
        val shared = DevicePathPolicy.MUMU_ROOT
        candidates += probe(DeviceRootKind.MUMU, "MuMu 共享文件", shared, shared)
        sdRoots(internal).forEach { root ->
            candidates += probe(DeviceRootKind.SD_CARD, "SD 卡", root, root)
        }
        DeviceLocations.resolve(candidates)
    }.getOrDefault(emptyList())

    /** 读取单层目录；读取失败返回可读提示，不抛出未捕获异常。 */
    suspend fun list(path: String, showHidden: Boolean = false): Result<DeviceListing> = withIo {
        currentCoroutineContext().ensureActive()
        val requested = DevicePathPolicy.normalize(path)
        if (requested.isEmpty() || !requested.startsWith("/")) throw DeviceStorageException("目录路径无效")
        if (DevicePathPolicy.isRestricted(requested)) {
            throw DeviceStorageException("系统限制访问 Android/data 与 Android/obb，无法打开此目录")
        }
        val dir = File(requested).canonicalFile
        val normalized = DevicePathPolicy.normalize(dir.path)
        if (DevicePathPolicy.isRestricted(normalized)) {
            throw DeviceStorageException("系统限制访问 Android/data 与 Android/obb，无法打开此目录")
        }
        if (!isInsideAllowedRoot(normalized)) throw DeviceStorageException("只能浏览设备共享存储中的目录")
        if (!dir.exists()) throw DeviceStorageException("目录不存在或已被移除：$normalized")
        if (!dir.isDirectory) throw DeviceStorageException("这不是文件夹：$normalized")
        if (!dir.canRead()) throw DeviceStorageException("无法读取此目录，请检查设备存储访问权限")
        val raw = dir.listFiles() ?: throw DeviceStorageException("读取目录失败：${dir.name}（可能无权限或存储已卸载）")
        val entries = ArrayList<DeviceEntry>(raw.size)
        for (child in raw) {
            // 大目录枚举期间响应协程取消，切换目录后旧请求不再继续占用 IO。
            currentCoroutineContext().ensureActive()
            val name = child.name ?: continue
            val childPath = DevicePathPolicy.childPath(normalized, name)
            if (DevicePathPolicy.isRestricted(childPath)) continue
            entries += DeviceEntry(
                path = childPath,
                name = name,
                isDirectory = child.isDirectory,
                sizeBytes = if (child.isFile) child.length() else 0L,
                lastModifiedMs = child.lastModified(),
            )
        }
        val volumeRoot = volumeRootFor(normalized)
        val rootLabel = when (volumeRoot) {
            internalRoot() -> "内部存储"
            DevicePathPolicy.MUMU_ROOT -> "MuMu 共享文件"
            else -> "SD 卡"
        }
        DeviceListing(
            path = normalized,
            volumeRoot = volumeRoot,
            rootLabel = rootLabel,
            breadcrumbs = DevicePathPolicy.breadcrumbs(rootLabel, volumeRoot, normalized),
            parent = DevicePathPolicy.parentOf(normalized, volumeRoot),
            entries = DeviceDirectoryPolicy.prepare(entries, showHidden),
            canWrite = dir.canWrite(),
        )
    }

    /** 在当前目录下新建文件夹；只允许在已探测到的设备存储入口内创建。 */
    suspend fun createFolder(parentPath: String, name: String): Result<String> = withIo {
        currentCoroutineContext().ensureActive()
        DevicePathPolicy.validateFolderName(name)?.let { throw DeviceStorageException(it) }
        val trimmed = name.trim()
        val requestedParent = DevicePathPolicy.normalize(parentPath)
        if (requestedParent.isEmpty() || !requestedParent.startsWith("/")) throw DeviceStorageException("当前目录无效")
        if (DevicePathPolicy.isRestricted(requestedParent)) throw DeviceStorageException("系统受限目录不能创建文件夹")
        val parent = File(requestedParent).canonicalFile
        val normalizedParent = DevicePathPolicy.normalize(parent.path)
        if (DevicePathPolicy.isRestricted(normalizedParent)) throw DeviceStorageException("系统受限目录不能创建文件夹")
        if (!isInsideAllowedRoot(normalizedParent)) throw DeviceStorageException("只能在自己设备存储入口内创建文件夹")
        if (!parent.isDirectory) throw DeviceStorageException("当前目录不存在或无法访问")
        if (!parent.canWrite()) throw DeviceStorageException("当前目录不可写，请检查设备存储权限")
        val target = File(parent, trimmed)
        if (target.exists()) throw DeviceStorageException("同名文件或文件夹已存在：$trimmed")
        if (!target.mkdir()) throw DeviceStorageException("无法创建文件夹：$trimmed（请检查存储权限或名称）")
        DevicePathPolicy.childPath(normalizedParent, trimmed)
    }

    private fun probe(kind: DeviceRootKind, label: String, path: String, volumeRoot: String): DeviceLocationCandidate {
        val normalized = DevicePathPolicy.normalize(path)
        val available = runCatching { File(normalized).let { it.isDirectory && it.canRead() } }.getOrDefault(false)
        return DeviceLocationCandidate(kind, label, normalized, DevicePathPolicy.normalize(volumeRoot), available)
    }

    @Suppress("DEPRECATION")
    private fun internalRoot(): String? {
        val raw = runCatching { Environment.getExternalStorageDirectory().absolutePath }.getOrNull() ?: return null
        if (raw.isBlank()) return null
        val canonical = runCatching { File(raw).canonicalPath }.getOrNull() ?: raw
        return DevicePathPolicy.normalize(canonical).takeIf { it.length > 1 }
    }

    /** 用应用专属外部目录反推可移动存储卷根（如 /storage/1234-ABCD），排除与内部存储同卷的路径。 */
    private fun sdRoots(internal: String?): List<String> {
        val dirs = runCatching { app.getExternalFilesDirs(null) }.getOrNull() ?: return emptyList()
        return dirs.filterNotNull().mapNotNull { dir ->
            val path = runCatching { DevicePathPolicy.normalize(dir.canonicalPath) }.getOrNull() ?: return@mapNotNull null
            val marker = "/Android/data/"
            val index = path.indexOf(marker, ignoreCase = true)
            if (index <= 0) return@mapNotNull null
            val root = path.substring(0, index)
            if (internal != null && DevicePathPolicy.isWithin(internal, root)) return@mapNotNull null
            root.takeIf { runCatching { File(it).isDirectory && File(it).canRead() }.getOrDefault(false) }
        }.distinct()
    }

    private fun externalRoots(): List<String> {
        val internal = internalRoot()
        val roots = ArrayList<String>()
        if (internal != null) roots += internal
        roots += sdRoots(internal)
        roots += DevicePathPolicy.MUMU_ROOT
        return roots.distinct()
    }

    private fun isInsideAllowedRoot(canonicalPath: String): Boolean {
        if (DevicePathPolicy.isRestricted(canonicalPath)) return false
        return externalRoots().any { DevicePathPolicy.isWithin(it, canonicalPath) }
    }

    private fun volumeRootFor(path: String): String {
        val roots = externalRoots()
        return roots.filter { DevicePathPolicy.isWithin(it, path) }.maxByOrNull { it.length } ?: path
    }

    private suspend fun <T> withIo(block: suspend () -> T): Result<T> = withContext(ioDispatcher) {
        try {
            Result.success(block())
        } catch (error: CancellationException) {
            // 取消必须继续向上传播，不能当作读取失败吞掉。
            throw error
        } catch (error: DeviceStorageException) {
            Result.failure(error)
        } catch (error: SecurityException) {
            Result.failure(DeviceStorageException("没有设备存储访问权限：${error.message ?: "访问被拒绝"}"))
        } catch (error: Exception) {
            Result.failure(DeviceStorageException(error.message ?: "设备存储访问失败"))
        }
    }
}