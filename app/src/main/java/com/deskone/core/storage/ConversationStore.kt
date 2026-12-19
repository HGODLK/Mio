package com.deskone.core.storage

import android.content.Context
import com.deskone.core.model.ChatThread
import java.io.File
import java.security.MessageDigest

/**
 * 会话持久化：仅保存本地文本历史，不保存 API Key。
 *
 * 新格式：state/threads/<安全名>-<哈希>.json，每个线程一个分片，只写本次有变化的线程；
 * 旧格式：state/threads.json（线程数组）在首次加载时迁移成逐线程分片，原文件改名为
 * threads.json.migrated 作为备份保留，绝不丢已有历史。
 * 单个分片损坏只跳过该线程，其它线程照常加载；损坏文件保持原样，不覆盖也不删除。
 */
class ConversationStore(stateDir: File) {
    constructor(context: Context) : this(File(context.filesDir, "state"))

    private val stateDir: File = stateDir
    private val legacyFile = File(stateDir, "threads.json")
    private val legacyBackup = File(stateDir, "threads.json.migrated")
    private val shardsDir = File(stateDir, "threads")

    /**
     * 读取所有可用线程：先读分片（逐文件隔离损坏），再处理旧 threads.json 的首次迁移。
     * 返回顺序按更新时间从新到旧（侧栏本身也按 updatedAt 排序，分片目录顺序不参与语义）。
     */
    fun load(): List<ChatThread> {
        val byId = LinkedHashMap<String, ChatThread>()
        for (file in shardFiles()) {
            // 单个文件解析失败只跳过它，绝不让一个坏分片拖垮整个线程列表。
            val thread = runCatching { ConversationCodec.decodeThread(file.readText()) }.getOrNull() ?: continue
            if (thread.id.isNotBlank() && thread.id !in byId) byId[thread.id] = thread
        }
        migrateLegacyIfNeeded(byId)
        return byId.values.sortedWith(
            compareByDescending<ChatThread> { it.updatedAt }.thenByDescending { it.createdAt }.thenBy { it.id },
        )
    }

    /**
     * 把旧 threads.json 迁移为分片。有效分片优先于旧文件；只有旧文件里存在、分片缺失或损坏的线程才补写分片。
     * 所有旧线程都安全落到分片后才把旧文件改名备份；任一分片写入失败则保留旧文件，下次启动重试（已写入的不会重复丢）。
     */
    private fun migrateLegacyIfNeeded(byId: MutableMap<String, ChatThread>) {
        if (!legacyFile.isFile) return
        val raw = runCatching { legacyFile.readText() }.getOrNull() ?: return
        val legacyThreads = ConversationCodec.decodeThreadsLenient(raw)
        var allSafe = true
        for (thread in legacyThreads) {
            if (thread.id.isBlank() || byId.containsKey(thread.id)) continue
            if (saveThread(thread)) byId[thread.id] = thread else allSafe = false
        }
        if (!allSafe) return
        // 旧文件改名保留备份，避免下次启动重复迁移或让已删除的线程重新冒出。
        runCatching {
            if (legacyBackup.exists()) legacyBackup.delete()
            if (!legacyFile.renameTo(legacyBackup)) {
                legacyBackup.writeText(raw)
                legacyFile.delete()
            }
        }
    }

    /** 只写一个线程的分片（原子替换：先写临时文件再改名）。失败返回 false，由调用方保留基线稍后重试。 */
    fun saveThread(thread: ChatThread): Boolean {
        if (thread.id.isBlank()) return false
        return runCatching {
            shardsDir.mkdirs()
            val target = shardFile(thread.id)
            val json = ConversationCodec.encodeThread(thread)
            val temp = File(shardsDir, "${target.name}.tmp")
            temp.writeText(json)
            if (!temp.renameTo(target)) {
                target.writeText(json)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    /** 删除一个线程的分片；分片本就不存在视为成功。 */
    fun deleteThread(threadId: String): Boolean {
        val target = shardFile(threadId)
        if (!target.exists()) return true
        return runCatching { target.delete() || !target.exists() }.getOrDefault(false)
    }

    /**
     * 兼容旧调用方的整份保存：写入所有应落盘线程的分片并清理不再存在的旧分片。
     * 草稿不落盘规则不变（空的新建/预备草稿不写入）；已落盘的分片不会被无关保存重写。
     */
    fun save(threads: List<ChatThread>) {
        val persistable = ThreadPersistPlanner.persistable(threads)
        val expected = HashSet<String>()
        for (thread in persistable) {
            expected += shardFile(thread.id).name
            saveThread(thread)
        }
        for (file in shardFiles()) {
            if (file.name !in expected) runCatching { file.delete() }
        }
    }

    private fun shardFiles(): List<File> =
        shardsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()

    /**
     * 线程 ID 到分片文件名：保留可读前缀（仅 ASCII 字母数字与 -_.），超长截断并追加 SHA-256 前 16 位十六进制，
     * 保证任意线程 ID（如含 / 的 agent-<key>）都映射到合法、定长、互不冲突且确定的文件名。
     */
    private fun shardFile(threadId: String): File {
        val safe = buildString {
            for (ch in threadId) {
                if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.') append(ch) else append('_')
            }
        }.trim('.').take(48).ifEmpty { "thread" }
        val digest = MessageDigest.getInstance("SHA-256").digest(threadId.toByteArray(Charsets.UTF_8))
        val hash = buildString(16) {
            for (index in 0 until 8) {
                val byte = digest[index].toInt() and 0xFF
                append("0123456789abcdef"[byte ushr 4])
                append("0123456789abcdef"[byte and 0x0F])
            }
        }
        return File(shardsDir, "$safe-$hash.json")
    }
}
