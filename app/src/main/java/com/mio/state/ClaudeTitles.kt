package com.mio.state

import com.mio.core.model.AgentBackend
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// Claude 的自动标题可能仅写入原生记录。按会话 ID 查找，兼容目录从工作副本迁移到直连。
internal class ClaudeTitles(private val projects: File, private val threads: ThreadRepository, private val scope: CoroutineScope) {
    private var job: Job? = null
    private var requested = false

    fun refresh() {
        requested = true
        if (job?.isActive == true) return
        job = scope.launch {
            while (requested) {
                requested = false
                for (pause in listOf(300L, 2000L, 7000L)) {
                    delay(pause)
                    val missing = threads.threads.value.filter {
                        it.backend == AgentBackend.CLAUDE_CODE && !it.isDraft && !it.archived &&
                            it.remoteSessionId != null && nativeTitle(it.title) == null
                    }
                    if (missing.isEmpty()) break
                    val titles = withContext(Dispatchers.IO) {
                        readClaudeTitles(projects, missing.mapNotNull { it.remoteSessionId?.substringAfter('/') }.toSet())
                    }
                    for (thread in missing) {
                        val key = thread.remoteSessionId ?: continue
                        val title = titles[key.substringAfter('/')] ?: continue
                        threads.updateThread(thread.id, persistNow = true) {
                            if (it.remoteSessionId == key && nativeTitle(it.title) == null) it.copy(title = title) else it
                        }
                    }
                }
            }
        }
    }
}

internal fun readClaudeTitles(projects: File, ids: Set<String>): Map<String, String> {
    val result = mutableMapOf<String, String>()
    val pending = ids.filter { it.matches(Regex("[a-zA-Z0-9_-]{1,128}")) }.toMutableSet()
    val root = runCatching { projects.canonicalFile }.getOrNull() ?: return result
    if (java.nio.file.Files.isSymbolicLink(projects.toPath())) return result
    for (dir in root.listFiles().orEmpty()) {
        if (pending.isEmpty()) break
        if (!dir.isDirectory || java.nio.file.Files.isSymbolicLink(dir.toPath())) continue
        for (id in pending.toList()) {
            val file = File(dir, "$id.jsonl")
            val title = runCatching {
                if (!file.isFile || java.nio.file.Files.isSymbolicLink(file.toPath())) return@runCatching null
                RandomAccessFile(file, "r").use { input ->
                    val length = input.length()
                    val size = minOf(length, 128 * 1024L).toInt()
                    input.seek(length - size)
                    val bytes = ByteArray(size)
                    input.readFully(bytes)
                    var auto: String? = null
                    var custom: String? = null
                    for (line in bytes.toString(Charsets.UTF_8).lineSequence()) {
                        if (!line.contains("ai-title") && !line.contains("custom-title")) continue
                        val row = runCatching { JSONObject(line) }.getOrNull() ?: continue
                        if (row.has("sessionId") && row.optString("sessionId") != id) continue
                        when (row.optString("type")) {
                            "ai-title" -> auto = nativeTitle(row.optString("aiTitle"))
                            "custom-title" -> custom = nativeTitle(row.optString("customTitle"))
                        }
                    }
                    custom ?: auto
                }
            }.getOrNull() ?: continue
            result[id] = title
            pending.remove(id)
        }
    }
    return result
}
