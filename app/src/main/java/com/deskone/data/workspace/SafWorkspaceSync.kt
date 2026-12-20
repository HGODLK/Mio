package com.deskone.data.workspace

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.data.storage.DevicePathPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SyncStatus { IDLE, SYNCING, SYNCED, OFFLINE, ERROR, CONFLICT, READ_ONLY }

data class WorkspaceSyncState(
    val status: SyncStatus = SyncStatus.IDLE,
    val processed: Int = 0,
    val total: Int = 0,
    val pulled: Int = 0,
    val pushed: Int = 0,
    val conflicts: List<String> = emptyList(),
    val message: String? = null,
    val lastSyncAt: Long = 0L,
)

/**
 * 外部源目录（SAF 文档树或设备共享存储路径）↔ rootfs 内真实工作副本的双向同步。
 * 以每个文件的 SHA-256 基线判断哪边发生变化；源目录离线/撤销授权时绝不推断删除，
 * 双方都改过的文件保留两份并标冲突，不静默覆盖。设备目录与 SAF 共用同一套判定表、工作副本与冲突状态。
 */
class SafWorkspaceSyncManager(
    private val context: Context,
    private val repository: WorkspaceRepository,
    private val scope: CoroutineScope,
) {
    private val _states = MutableStateFlow<Map<String, WorkspaceSyncState>>(emptyMap())
    val states: StateFlow<Map<String, WorkspaceSyncState>> = _states.asStateFlow()
    private val mutex = Mutex()

    fun stateFor(projectId: String): WorkspaceSyncState = _states.value[projectId] ?: WorkspaceSyncState()

    // 同一工作区一次只排一个扫描。扫描期间产生的变更合并到下一次。
    private val scheduled = mutableSetOf<String>()
    private val dirty = mutableSetOf<String>()

    fun syncAsync(project: Project) {
        if (project.storageKind != WorkspaceStorageKind.SAF_WORKING_COPY) return
        synchronized(scheduled) {
            if (!scheduled.add(project.id)) {
                dirty.add(project.id)
                return
            }
        }
        scope.launch(Dispatchers.IO) {
            do {
                try {
                    syncNow(project)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    synchronized(scheduled) { scheduled.remove(project.id); dirty.remove(project.id) }
                    throw cancel
                } catch (error: Exception) {
                    update(project.id) { it.copy(status = SyncStatus.ERROR, message = error.message ?: "同步失败") }
                }
                val repeat = synchronized(scheduled) {
                    if (dirty.remove(project.id)) true else {
                        scheduled.remove(project.id)
                        false
                    }
                }
            } while (repeat)
        }
    }

    fun resolveConflict(project: Project, relativePath: String, keepSource: Boolean) {
        scope.launch(Dispatchers.IO) {
            val deviceSource = DeviceWorkspaceSource.decode(project.sourceTreeUri)
            var deviceResolved = false
            mutex.withLock {
                if (deviceSource != null) {
                    deviceResolved = resolveDeviceConflictLocked(project, File(deviceSource), relativePath, keepSource)
                    return@withLock
                }
                val root = documentRoot(project) ?: run { update(project.id) { it.copy(status = SyncStatus.OFFLINE, message = "源目录离线或授权已撤销") }; return@withLock }
                val workRoot = repository.root(project).canonicalFile
                val workFile = runCatching { repository.safeFile(project, relativePath) }.getOrNull() ?: return@withLock
                runCatching {
                    if (keepSource) {
                        val source = findSource(root, relativePath) ?: error("源目录里已找不到该文件")
                        pullFile(source, workFile)
                    } else {
                        val source = findSource(root, relativePath)
                        if (source != null) writeSource(source, workFile)
                        else {
                            val parent = ensureDirectory(root, relativePath.substringBeforeLast('/', ""))
                            val created = parent?.createFile(mimeOf(relativePath), relativePath.substringAfterLast('/')) ?: error("无法在源目录创建文件")
                            writeSource(created, workFile)
                        }
                    }
                    Unit
                }.onFailure { error -> update(project.id) { it.copy(status = SyncStatus.ERROR, message = "解决冲突失败：${error.message}") } }
            }
            if (deviceSource != null) {
                if (deviceResolved) syncNow(project)
            } else if (_states.value[project.id]?.status != SyncStatus.ERROR) {
                // 解除互斥后走正常同步刷新基线。
                syncNow(project)
            }
        }
    }

    suspend fun syncNow(project: Project): Boolean = withContext(Dispatchers.IO) {
        if (project.storageKind != WorkspaceStorageKind.SAF_WORKING_COPY) return@withContext false
        mutex.withLock {
            val deviceSource = DeviceWorkspaceSource.decode(project.sourceTreeUri)
            if (deviceSource != null) return@withLock syncDeviceLocked(project, File(deviceSource))
            val id = project.id
            val previous = stateFor(id)
            val root = documentRoot(project)
            if (root == null || !root.canRead()) {
                update(id) { it.copy(status = SyncStatus.OFFLINE, message = "外部目录离线或授权已撤销，未推断任何文件被删除；请重新授权后再同步") }
                return@withLock false
            }
            val readOnly = !root.canWrite()
            val workRoot = repository.root(project).canonicalFile
            if (!workRoot.isDirectory && !workRoot.mkdirs()) {
                update(id) { it.copy(status = SyncStatus.ERROR, message = "无法创建运行时工作副本目录") }
                return@withLock false
            }
            val base = loadBase(id).toMutableMap()
            val sourceFiles = LinkedHashMap<String, DocumentFile>()
            try {
                scanSource(root, "", sourceFiles)
            } catch (error: Throwable) {
                update(id) { it.copy(status = SyncStatus.OFFLINE, message = "读取外部目录失败：${error.message ?: "设备已断开"}；未删除任何工作副本文件") }
                return@withLock false
            }
            val workFiles = scanWork(workRoot)
            val paths = LinkedHashSet<String>().apply { addAll(sourceFiles.keys); addAll(workFiles.keys); addAll(base.keys) }
            val total = paths.size
            val conflicts = ArrayList<String>()
            var processed = 0
            var pulled = 0
            var pushed = 0
            var readOnlyBlocked = false
            update(id) { it.copy(status = SyncStatus.SYNCING, processed = 0, total = total, pulled = 0, pushed = 0, conflicts = emptyList(), message = if (readOnly) "源目录为只读，仅拉取外部修改" else null) }
            try {
                for (path in paths) {
                    val source = sourceFiles[path]
                    val work = workFiles[path]
                    val baseHash = base[path]
                    val sourceHash = source?.let { digestStream(context.contentResolver.openInputStream(it.uri) ?: error("无法读取源文件 $path")) }
                    val workHash = work?.let { digestFile(it) }
                    when (SafSyncDecision.decide(source != null, work != null, sourceHash, workHash, baseHash, readOnly)) {
                        SafSyncAction.NONE -> base.remove(path)
                        SafSyncAction.PULL -> {
                            if (source != null) {
                                pullFile(source, safeWork(workRoot, path))
                                pulled++
                                sourceHash?.let { base[path] = it }
                            }
                        }
                        SafSyncAction.PUSH -> if (work != null) {
                            ensurePush(root, path, work)
                            pushed++
                            workHash?.let { base[path] = it }
                        }
                        SafSyncAction.PUSH_BLOCKED_READ_ONLY -> readOnlyBlocked = true
                        SafSyncAction.DELETE_WORK -> {
                            // 外部已删除且工作副本未改：只镜像删除工作副本，绝不动源目录。
                            work?.delete()
                            base.remove(path)
                        }
                        SafSyncAction.UPDATE_BASE -> if (source != null) {
                            sourceHash?.let { base[path] = it }
                        } else {
                            base.remove(path)
                        }
                        SafSyncAction.CONFLICT -> {
                            conflicts += path
                            if (source != null && work != null) preserveConflictCopy(workRoot, path, source)
                            else if (source == null && work != null) {
                                update(id) { it.copy(message = "源目录文件已不存在但工作副本有改动，已保留本地版本") }
                            }
                        }
                    }
                    processed++
                    if (processed == total || processed % maxOf(5, total / 100) == 0) {
                        update(id) { it.copy(processed = processed, total = total, pulled = pulled, pushed = pushed) }
                    }
                }
                saveBase(id, base)
                val now = System.currentTimeMillis()
                val status = when {
                    conflicts.isNotEmpty() -> SyncStatus.CONFLICT
                    readOnlyBlocked || readOnly -> SyncStatus.READ_ONLY
                    else -> SyncStatus.SYNCED
                }
                val message = when {
                    conflicts.isNotEmpty() -> "发现 ${conflicts.size} 个冲突，双方内容均已保留；请选择保留外部版本或工作副本版本"
                    readOnlyBlocked -> "工作副本的改动无法写回只读源目录，请检查存储权限"
                    readOnly -> "源目录只读，已拉取外部修改"
                    total == 0 -> "源目录与工作副本均未发现可同步的文件，请检查目录和读取权限"
                    else -> "已同步"
                }
                update(id) {
                    it.copy(status = status, processed = total, total = total, pulled = pulled, pushed = pushed, conflicts = conflicts, message = message, lastSyncAt = now)
                }
                true
            } catch (error: Throwable) {
                saveBase(id, base)
                update(id) { it.copy(status = SyncStatus.ERROR, processed = processed, total = total, pulled = pulled, pushed = pushed, conflicts = conflicts, message = "同步中断：${error.message ?: "读写失败"}；已成功项保留基线，未完成项下次继续") }
                false
            }
        }
    }

    private fun update(id: String, transform: (WorkspaceSyncState) -> WorkspaceSyncState) {
        _states.value = _states.value + (id to transform(stateFor(id)))
    }

    /**
     * 设备目录源的同步主体：与 SAF 共用 SafSyncDecision 判定表和 SHA-256 基线，只是源目录操作从 DocumentFile 换成 File。
     * 只读设备目录不会写回；设备上已变化或双方都改过的文件不会静默覆盖，冲突时把设备版本保留到工作副本的冲突副本。
     */
    private fun syncDeviceLocked(project: Project, sourceDir: File): Boolean {
        val id = project.id
        val root = runCatching { sourceDir.canonicalFile }.getOrNull()
        if (root == null || !root.isDirectory || !root.canRead()) {
            update(id) { it.copy(status = SyncStatus.OFFLINE, message = "设备目录离线或不可访问，未推断任何文件被删除；请检查存储权限后再同步") }
            return false
        }
        if (DevicePathPolicy.isRestricted(root.path)) {
            update(id) { it.copy(status = SyncStatus.ERROR, message = "设备目录位于系统受限区域（Android/data 或 Android/obb），无法同步") }
            return false
        }
        val readOnly = !root.canWrite()
        val workRoot = repository.root(project).canonicalFile
        if (!workRoot.isDirectory && !workRoot.mkdirs()) {
            update(id) { it.copy(status = SyncStatus.ERROR, message = "无法创建运行时工作副本目录") }
            return false
        }
        val base = loadBase(id).toMutableMap()
        val sourceFiles = LinkedHashMap<String, File>()
        try {
            scanDeviceSource(root.path, root, "", sourceFiles)
        } catch (error: Throwable) {
            update(id) { it.copy(status = SyncStatus.OFFLINE, message = "读取设备目录失败：${error.message ?: "存储不可用"}；未删除任何工作副本文件") }
            return false
        }
        val workFiles = scanWork(workRoot)
        val paths = LinkedHashSet<String>().apply { addAll(sourceFiles.keys); addAll(workFiles.keys); addAll(base.keys) }
        val total = paths.size
        val conflicts = ArrayList<String>()
        var processed = 0
        var pulled = 0
        var pushed = 0
        var readOnlyBlocked = false
        update(id) { it.copy(status = SyncStatus.SYNCING, processed = 0, total = total, pulled = 0, pushed = 0, conflicts = emptyList(), message = if (readOnly) "设备目录为只读，仅拉取设备上的修改" else null) }
        return try {
            for (path in paths) {
                val source = sourceFiles[path]
                val work = workFiles[path]
                val baseHash = base[path]
                val sourceHash = source?.let { digestFile(it) }
                val workHash = work?.let { digestFile(it) }
                when (SafSyncDecision.decide(source != null, work != null, sourceHash, workHash, baseHash, readOnly)) {
                    SafSyncAction.NONE -> base.remove(path)
                    SafSyncAction.PULL -> {
                        if (source != null) {
                            pullDeviceFile(source, safeWork(workRoot, path))
                            pulled++
                            sourceHash?.let { base[path] = it }
                        }
                    }
                    SafSyncAction.PUSH -> if (work != null) {
                        writeDeviceSource(root, path, work)
                        pushed++
                        workHash?.let { base[path] = it }
                    }
                    SafSyncAction.PUSH_BLOCKED_READ_ONLY -> readOnlyBlocked = true
                    SafSyncAction.DELETE_WORK -> {
                        // 设备上已删除且工作副本未改：只删除工作副本，绝不动设备原目录。
                        work?.delete()
                        base.remove(path)
                    }
                    SafSyncAction.UPDATE_BASE -> if (source != null) {
                        sourceHash?.let { base[path] = it }
                    } else {
                        base.remove(path)
                    }
                    SafSyncAction.CONFLICT -> {
                        conflicts += path
                        if (source != null && work != null) preserveDeviceConflictCopy(workRoot, path, source)
                        else if (source == null && work != null) {
                            update(id) { it.copy(message = "设备上的文件已不存在但工作副本有改动，已保留本地版本") }
                        }
                    }
                }
                processed++
                if (processed == total || processed % maxOf(5, total / 100) == 0) {
                    update(id) { it.copy(processed = processed, total = total, pulled = pulled, pushed = pushed) }
                }
            }
            saveBase(id, base)
            val now = System.currentTimeMillis()
            val status = when {
                conflicts.isNotEmpty() -> SyncStatus.CONFLICT
                readOnlyBlocked || readOnly -> SyncStatus.READ_ONLY
                else -> SyncStatus.SYNCED
            }
            val message = when {
                conflicts.isNotEmpty() -> "发现 ${conflicts.size} 个冲突，双方内容均已保留；请选择保留设备版本或工作副本版本"
                readOnlyBlocked -> "工作副本的改动无法写回只读设备目录，请检查存储权限"
                readOnly -> "设备目录只读，已拉取设备上的修改"
                total == 0 -> "源目录与工作副本均未发现可同步的文件，请检查目录和读取权限"
                else -> "已同步"
            }
            update(id) {
                it.copy(status = status, processed = total, total = total, pulled = pulled, pushed = pushed, conflicts = conflicts, message = message, lastSyncAt = now)
            }
            true
        } catch (error: Throwable) {
            saveBase(id, base)
            update(id) { it.copy(status = SyncStatus.ERROR, processed = processed, total = total, pulled = pulled, pushed = pushed, conflicts = conflicts, message = "同步中断：${error.message ?: "读写失败"}；已成功项保留基线，未完成项下次继续") }
            false
        }
    }

    private fun resolveDeviceConflictLocked(project: Project, sourceDir: File, relativePath: String, keepSource: Boolean): Boolean {
        val id = project.id
        val root = runCatching { sourceDir.canonicalFile }.getOrNull()
        if (root == null || !root.isDirectory || !root.canRead()) {
            update(id) { it.copy(status = SyncStatus.OFFLINE, message = "设备目录离线或不可访问") }
            return false
        }
        val workFile = runCatching { repository.safeFile(project, relativePath) }.getOrNull()
            ?: run {
                update(id) { it.copy(status = SyncStatus.ERROR, message = "解决冲突失败：工作副本路径无效") }
                return false
            }
        val sourceFile = runCatching { safeDeviceTarget(root, relativePath) }.getOrNull()?.takeIf { it.isFile }
        return runCatching {
            if (keepSource) {
                if (sourceFile == null) error("设备目录里已找不到该文件")
                pullDeviceFile(sourceFile, workFile)
            } else {
                if (!workFile.isFile) error("工作副本里已找不到该文件")
                // 只有用户明确选择“用工作副本”才写回设备；writeDeviceSource 也处理设备文件已删除时重新创建。
                writeDeviceSource(root, relativePath, workFile)
            }
            Unit
        }.fold(
            onSuccess = { true },
            onFailure = { error ->
                update(id) { it.copy(status = SyncStatus.ERROR, message = "解决冲突失败：${error.message}") }
                false
            },
        )
    }

    private fun scanDeviceSource(rootPath: String, dir: File, prefix: String, out: MutableMap<String, File>) {
        val children = dir.listFiles() ?: throw java.io.IOException("无法读取设备目录 ${dir.path}")
        for (child in children) {
            val name = child.name
            if (name.startsWith(".deskone-conflict-") || name.startsWith(".deskone-sync-")) continue
            // 跳过符号链接，避免链接成环或把同步范围带出设备源目录。
            if (runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)) continue
            val relative = if (prefix.isEmpty()) name else "$prefix/$name"
            val canonical = runCatching { child.canonicalPath }.getOrNull() ?: continue
            // 防止符号链接把同步范围带出设备源目录。
            if (canonical != rootPath && !canonical.startsWith(rootPath + File.separator)) continue
            if (child.isDirectory) {
                if (name in IGNORED_DIRS) continue
                if (DevicePathPolicy.isRestricted(child.path)) continue
                scanDeviceSource(rootPath, child, relative, out)
            } else if (child.isFile) {
                out[relative] = child
            }
        }
    }

    private fun safeDeviceTarget(root: File, relative: String): File {
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, relative).canonicalFile
        require(target.path == canonicalRoot.path || target.path.startsWith(canonicalRoot.path + File.separator)) { "非法设备目录路径" }
        return target
    }

    private fun pullDeviceFile(source: File, target: File) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".deskone-sync-${System.nanoTime()}.tmp")
        try {
            source.inputStream().use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
            moveReplacing(temp, target, "工作副本文件 ${target.name}")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun writeDeviceSource(root: File, relative: String, source: File) {
        val target = safeDeviceTarget(root, relative)
        if (target.exists() && !target.isFile) error("设备上的同名路径不是文件：$relative")
        val parent = target.parentFile ?: error("无法确定设备目标文件夹：$relative")
        if (!parent.isDirectory && !parent.mkdirs()) error("无法在设备目录创建文件夹：${parent.name}")
        val temp = File(parent, ".deskone-sync-${System.nanoTime()}.tmp")
        try {
            source.inputStream().use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
            moveReplacing(temp, target, relative)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** 优先原子替换，不支持时退化为普通替换，最后才回退到临时文件覆盖复制。 */
    private fun moveReplacing(temp: File, target: File, label: String) {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            return
        } catch (_: Exception) {
            // 某些外部存储文件系统不支持原子移动，继续尝试普通替换。
        }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (_: Exception) {
            // 继续尝试临时文件覆盖复制。
        }
        if (target.exists() && !target.delete()) error("无法替换 $label")
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    private fun preserveDeviceConflictCopy(workRoot: File, path: String, source: File) {
        val work = safeWork(workRoot, path)
        val name = path.substringAfterLast('/')
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val copy = File(work.parentFile, ".deskone-conflict-$name-$stamp")
        if (copy.exists()) return
        copy.parentFile?.mkdirs()
        source.inputStream().use { input -> copy.outputStream().use { out -> input.copyTo(out) } }
    }

    private fun documentRoot(project: Project): DocumentFile? {
        val uri = project.sourceTreeUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return null
        val root = runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull() ?: return null
        return root.takeIf { runCatching { it.exists() && it.isDirectory && it.canRead() }.getOrDefault(false) }
    }

    private fun scanSource(dir: DocumentFile, prefix: String, out: MutableMap<String, DocumentFile>) {
        val children = dir.listFiles()
        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".deskone-conflict-")) continue
            val relative = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                if (name in IGNORED_DIRS) continue
                scanSource(child, relative, out)
            } else if (child.isFile) {
                out[relative] = child
            }
        }
    }

    private fun scanWork(root: File): Map<String, File> {
        val out = LinkedHashMap<String, File>()
        val pending = ArrayDeque<Pair<File, String>>()
        pending.add(root to "")
        while (pending.isNotEmpty()) {
            val (dir, prefix) = pending.removeLast()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                val name = child.name
                if (name.startsWith(".deskone-conflict-") || name.startsWith(".deskone-sync-")) continue
                val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                if (child.isDirectory) {
                    if (name !in IGNORED_DIRS) pending.add(child to relative)
                } else if (child.isFile) out[relative] = child
            }
        }
        return out
    }

    private fun safeWork(root: File, relative: String): File {
        val target = File(root, relative).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) { "非法工作副本路径" }
        return target
    }

    private fun pullFile(source: DocumentFile, target: File) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".deskone-sync-${System.nanoTime()}.tmp")
        try {
            val input = context.contentResolver.openInputStream(source.uri) ?: error("无法打开源文件 ${source.name}")
            input.use { stream -> temp.outputStream().use { out -> stream.copyTo(out) } }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun writeSource(target: DocumentFile, source: File) {
        val output = context.contentResolver.openOutputStream(target.uri, "wt") ?: error("无法写入源目录 ${target.name}")
        output.use { out -> source.inputStream().use { input -> input.copyTo(out) } }
    }

    private fun ensurePush(root: DocumentFile, relative: String, source: File) {
        val existing = findSource(root, relative)
        if (existing != null) { writeSource(existing, source); return }
        val parent = ensureDirectory(root, relative.substringBeforeLast('/', "")) ?: error("无法创建源目录文件夹")
        val created = parent.createFile(mimeOf(relative), relative.substringAfterLast('/')) ?: error("无法在源目录创建 ${relative.substringAfterLast('/')}")
        writeSource(created, source)
    }

    private fun findSource(root: DocumentFile, relative: String): DocumentFile? {
        var current = root
        val parts = relative.split('/')
        parts.forEachIndexed { index, name ->
            val next = current.findFile(name) ?: return null
            if (index == parts.lastIndex) return next.takeIf { it.isFile }
            if (!next.isDirectory) return null
            current = next
        }
        return null
    }

    private fun ensureDirectory(root: DocumentFile, relativeDir: String): DocumentFile? {
        var current = root
        if (relativeDir.isBlank()) return current
        for (name in relativeDir.split('/')) {
            if (name.isBlank()) continue
            val existing = current.findFile(name)
            current = when {
                existing?.isDirectory == true -> existing
                existing != null -> return null
                else -> current.createDirectory(name) ?: return null
            }
        }
        return current
    }

    private fun preserveConflictCopy(workRoot: File, path: String, source: DocumentFile) {
        val work = safeWork(workRoot, path)
        val name = path.substringAfterLast('/')
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val copy = File(work.parentFile, ".deskone-conflict-$name-$stamp")
        if (copy.exists()) return
        context.contentResolver.openInputStream(source.uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } }
    }

    private fun digestFile(file: File): String =
        file.inputStream().use { digestStream(it) }

    private fun digestStream(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        input.use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun baseFile(id: String): File = File(File(context.filesDir, "workspace_sync"), "$id.json")

    private fun loadBase(id: String): Map<String, String> {
        val file = baseFile(id)
        if (!file.isFile) return emptyMap()
        return runCatching {
            val json = JSONObject(file.readText())
            json.keys().asSequence().associateWith { json.optString(it) }.filterValues { it.isNotBlank() }
        }.getOrDefault(emptyMap())
    }

    private fun saveBase(id: String, values: Map<String, String>) {
        val file = baseFile(id)
        file.parentFile?.mkdirs()
        val json = JSONObject()
        values.forEach { (key, value) -> json.put(key, value) }
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.toString())
        if (!temp.renameTo(file)) { file.writeText(json.toString()); temp.delete() }
    }

    private fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"; "txt", "log" -> "text/plain"; "csv" -> "text/csv"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "pdf" -> "application/pdf"; "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"
        "json" -> "application/json"; "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    private companion object {
        val IGNORED_DIRS = setOf(".git", "node_modules", "build", ".gradle", ".venv", "__pycache__", ".cache", "dist", "target")
    }
}
