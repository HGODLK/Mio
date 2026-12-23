package com.mio.task

import android.content.Context
import com.mio.core.model.Project
import com.mio.data.workspace.WorkspaceRepository
import com.mio.data.workspace.directAllowed
import com.mio.data.workspace.readableWorkspace
import com.mio.data.workspace.workspaceGranted
import com.mio.engine.files.GuestFiles
import com.mio.engine.runtime.AgentHostLaunch
import com.mio.engine.runtime.PhoneStorage
import com.mio.engine.runtime.RuntimeManifest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 在容器内的工作区目录执行一条命令；取消或超时会结束它启动的全部子进程。 */
internal class GuestCommand(private val context: Context, private val workspaces: WorkspaceRepository) {
    suspend fun run(project: Project, command: String, directory: String, timeoutMs: Long): CommandResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        fun failed(reason: String) = CommandResult(null, "", System.currentTimeMillis() - started, reason)
        val root = project.guestPath ?: return@withContext failed("工作区不可用")
        val work = runCatching { File(workspaces.root(project), directory).canonicalFile }.getOrNull()
        val base = runCatching { workspaces.root(project).canonicalFile }.getOrNull()
        if (work == null || base == null || !work.isDirectory || !(work.path + File.separator).startsWith(base.path + File.separator)) {
            return@withContext failed("目录不存在或不在工作区内：$directory")
        }
        val process = try { start(root.trimEnd('/') + if (directory.isBlank()) "" else "/" + directory.trim('/'), command, root) }
            catch (error: Exception) { return@withContext failed("运行环境不可用：${error.message}") }
        val output = StringBuilder()
        val reader = Thread({
            runCatching {
                process.inputStream.bufferedReader().use { input ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        synchronized(output) {
                            output.append(buffer, 0, count)
                            if (output.length > KEEP * 2) output.delete(0, output.length - KEEP)
                        }
                    }
                }
            }
        }, "task-check").apply { isDaemon = true; start() }
        try {
            while (process.isAlive && System.currentTimeMillis() - started < timeoutMs) delay(120)
            val timedOut = process.isAlive
            if (timedOut) end(process)
            reader.join(1500)
            val text = synchronized(output) { output.toString() }
            CommandResult(if (timedOut) null else process.exitValue(), text, System.currentTimeMillis() - started,
                if (timedOut) "执行超时，已停止" else null)
        } finally { if (process.isAlive) end(process) }
    }

    // 先正常结束，让 PRoot 按 --kill-on-exit 收走子进程；仍未退出才强制结束这一个进程。
    private fun end(process: Process) {
        process.destroy()
        if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
    }

    private fun start(directory: String, command: String, root: String): Process {
        val rootfs = GuestFiles.rootfs(context)
        check(File(rootfs, "bin").exists()) { "运行环境尚未安装" }
        val native = context.applicationInfo.nativeLibraryDir
        val manifest = RuntimeManifest.load(context)
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val argv = AgentHostLaunch.prootArgv(native, rootfs, tmp.path, manifest,
            extraEnv = mapOf("LANG" to "C.UTF-8", "TERM" to "dumb", "CI" to "1"),
            guestArgv = listOf("/bin/sh", "-c", "cd \"\$1\" && exec /bin/bash -lc \"\$2\"", "mio-check", directory, command),
            phoneStorageBinds = if (directAllowed(context)) PhoneStorage.binds()
                else if (workspaceGranted(context) && readableWorkspace(root)) listOf(root) else emptyList())
        val builder = ProcessBuilder(argv).directory(context.filesDir).redirectErrorStream(true)
        builder.environment().apply { clear(); putAll(AgentHostLaunch.hostEnv(manifest, rootfs, tmp.path, native)) }
        return builder.start().also { it.outputStream.close() }
    }

    /** 只遍历工作区内的普通文件，不跟随符号链接；跳过版本库与依赖目录。 */
    suspend fun files(project: Project, pattern: String): Map<String, String> = withContext(Dispatchers.IO) {
        val root = workspaces.root(project).canonicalFile
        val match = pathPattern(pattern)
        val result = LinkedHashMap<String, String>()
        root.walkTopDown().onEnter { dir ->
            dir == root || dir.name !in SKIPPED && !java.nio.file.Files.isSymbolicLink(dir.toPath())
        }.forEach { file ->
            if (!file.isFile || java.nio.file.Files.isSymbolicLink(file.toPath())) return@forEach
            val path = file.relativeTo(root).invariantSeparatorsPath
            if (match.matches(path)) result[path] = "${file.length()}:${file.lastModified()}"
        }
        result
    }

    private companion object {
        const val KEEP = 64_000
        val SKIPPED = setOf(".git", "node_modules", ".gradle")
    }
}
