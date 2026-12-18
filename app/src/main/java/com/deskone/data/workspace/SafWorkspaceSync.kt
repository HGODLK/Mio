package com.deskone.data.workspace

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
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
 * SAF 源目录 ↔ rootfs 内真实工作副本的双向同步。以每个文件的 SHA-256 基线判断哪边发生变化；
 * 源目录离线/撤销授权时绝不推断删除，双方都改过的文件保留两份并标冲突，不静默覆盖。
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

    fun syncAsync(project: Project) {
        if (project.storageKind != WorkspaceStorageKind.SAF_WORKING_COPY) return
        scope.launch { syncNow(project) }
    }

    fun resolveConflict(project: Project, relativePath: String, keepSource: Boolean) {
        scope.launch {
            mutex.withLock {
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
                if (_states.value[project.id]?.status != SyncStatus.ERROR) {
                    // 解除互斥后走正常同步刷新基线。
                }
            }
            if (_states.value[project.id]?.status != SyncStatus.ERROR) syncNow(project)
        }
    }

    suspend fun syncNow(project: Project): Boolean = withContext(Dispatchers.IO) {
        if (project.storageKind != WorkspaceStorageKind.SAF_WORKING_COPY) return@withContext false
        mutex.withLock {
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
                    when {
                        source == null && work == null -> {
                            base.remove(path)
                        }
                        source == null && work != null -> {
                            when {
                                baseHash == null -> {
                                    if (readOnly) readOnlyBlocked = true
                                    else { ensurePush(root, path, work); pushed++; base[path] = workHash!! }
                                }
                                workHash == baseHash -> {
                                    // 外部已删除且工作副本未改，镜像删除工作副本，绝不动源目录。
                                    work.delete()
                                    base.remove(path)
                                }
                                else -> {
                                    conflicts += path
                                    update(id) { it.copy(message = "源目录文件已不存在但工作副本有改动，已保留本地版本") }
                                }
                            }
                        }
                        source != null && work == null -> {
                            when {
                                baseHash == null -> { pullFile(source, safeWork(workRoot, path)); pulled++; base[path] = sourceHash!! }
                                sourceHash == baseHash -> conflicts += path
                                else -> conflicts += path
                            }
                        }
                        source != null && work != null -> {
                            when {
                                sourceHash == workHash -> base[path] = sourceHash!!
                                baseHash == null -> {
                                    // 基线未知时两边都有不同内容：不假设哪边更新，保留外部版本副本并交给用户决定。
                                    conflicts += path
                                    preserveConflictCopy(workRoot, path, source)
                                }
                                workHash == baseHash -> { pullFile(source, work); pulled++; base[path] = sourceHash!! }
                                sourceHash == baseHash -> {
                                    if (readOnly) readOnlyBlocked = true
                                    else { writeSource(source, work); pushed++; base[path] = workHash!! }
                                }
                                else -> {
                                    // 两边相对基线都有修改：不覆盖任何一边，在工作副本另存源版本供比对。
                                    conflicts += path
                                    preserveConflictCopy(workRoot, path, source)
                                }
                            }
                        }
                    }
                    processed++
                    if (processed == total || processed % 5 == 0) {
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
                if (name.startsWith(".deskone-conflict-")) continue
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
