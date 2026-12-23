package com.mio.ports

import android.os.Process
import android.system.Os
import java.io.File

/** 一个进程的身份：编号可能被复用，因此连同启动时间一起核对。 */
internal data class ProcessId(val pid: Int, val started: String)
internal data class PortOwner(val id: ProcessId, val command: String)

/** 只读取本应用自己的进程；系统不开放监听表时返回空，不做猜测。 */
internal object ProcessTree {
    private fun stat(pid: Int): List<String>? = runCatching { File("/proc/$pid/stat").readText().substringAfterLast(')').trim().split(' ') }.getOrNull()
    private fun parent(pid: Int) = stat(pid)?.getOrNull(1)?.toIntOrNull()
    private fun started(pid: Int) = stat(pid)?.getOrNull(19)

    fun listening(): List<Listening>? {
        val tables = listOf("/proc/net/tcp", "/proc/net/tcp6").mapNotNull { path -> runCatching { File(path).readText() }.getOrNull()?.takeIf { it.lines().size > 1 } }
        return if (tables.isEmpty()) null else tables.flatMap(::parseListening)
    }

    /** 监听套接字对应的进程。 */
    fun owners(inodes: Set<Long>): Map<Long, PortOwner> {
        val result = HashMap<Long, PortOwner>()
        for (dir in File("/proc").listFiles().orEmpty()) {
            val pid = dir.name.toIntOrNull() ?: continue
            if (pid == Process.myPid() || runCatching { Os.stat(dir.path).st_uid }.getOrNull() != Process.myUid()) continue
            for (fd in File(dir, "fd").list().orEmpty()) {
                val inode = runCatching { Os.readlink("${dir.path}/fd/$fd") }.getOrNull()?.takeIf { it.startsWith("socket:[") }?.drop(8)?.dropLast(1)?.toLongOrNull()
                if (inode != null && inode in inodes) result[inode] = PortOwner(ProcessId(pid, started(pid) ?: continue), command(pid))
            }
        }
        return result
    }

    /** 命令行只保留程序和首个参数，避免带出凭据。 */
    private fun command(pid: Int): String = runCatching {
        File("/proc/$pid/cmdline").readText().split('\u0000').filter { it.isNotEmpty() && !it.startsWith("-") }.take(2).joinToString(" ") { it.substringAfterLast('/') }
    }.getOrDefault("").ifBlank { "进程 $pid" }

    fun descends(pid: Int, ancestor: Int): Boolean {
        var current = pid
        repeat(64) {
            if (current == ancestor) return true
            current = parent(current)?.takeIf { it > 1 } ?: return false
        }
        return false
    }

    /** 身份仍一致时才请求正常退出。 */
    fun terminate(id: ProcessId): Boolean {
        if (started(id.pid) != id.started || runCatching { Os.stat("/proc/${id.pid}").st_uid }.getOrNull() != Process.myUid()) return false
        Process.sendSignal(id.pid, 15)
        return true
    }
}
