package com.deskone.data.terminal

import android.content.Context
import com.deskone.core.model.Project
import com.deskone.engine.runtime.AgentHostLaunch
import com.deskone.engine.runtime.RuntimeManifest
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update

/** 会话按工作区隔离，抽屉收起不关闭进程，显式退出才回收。 */
class GuestPty(private val context: Context, private val scope: CoroutineScope) {
    data class State(val output: String = "", val alive: Boolean = true)
    private class Session(val owner: String) {
        val input = Channel<String>(32)
        val state = MutableStateFlow(State())
        lateinit var job: Job
    }
    private val sessions = mutableMapOf<String, Session>()
    private val selected = MutableStateFlow<Session?>(null)
    private var project: Project? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    val state = selected.flatMapLatest { it?.state ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun select(next: Project) {
        project = next
        selected.value = sessions[next.id]
    }

    fun start() {
        val owner = project ?: return
        if (sessions[owner.id]?.state?.value?.alive == true) return
        val session = Session(owner.id)
        sessions[owner.id] = session
        selected.value = session
        session.job = scope.launch(Dispatchers.IO) {
            try {
                val process = launchShell(owner.guestPath ?: "/root/workspace")
                try {
                    coroutineScope {
                        val reader = launch(Dispatchers.IO) {
                            val buffer = CharArray(4096)
                            process.inputStream.bufferedReader().use { stream ->
                                while (isActive) {
                                    val count = stream.read(buffer)
                                    if (count < 0) break
                                    val chunk = String(buffer, 0, count)
                                    session.state.update { it.copy(output = (it.output + chunk).takeLast(100_000)) }
                                }
                            }
                        }
                        val writer = launch(Dispatchers.IO) {
                            for (chunk in session.input) {
                                process.outputStream.write(chunk.toByteArray())
                                process.outputStream.flush()
                            }
                        }
                        try {
                            reader.join()
                        } finally {
                            writer.cancel()
                            process.destroy()
                        }
                    }
                } finally {
                    process.destroyForcibly()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                session.state.update { it.copy(output = it.output + "\n终端异常：${e.message}") }
            } finally {
                session.input.close()
                session.state.update { it.copy(alive = false, output = it.output + "\n[会话已结束]") }
            }
        }
    }

    fun send(owner: String, text: String): Boolean {
        val session = selected.value ?: return false
        return session.owner == owner && session.input.trySend(text).isSuccess
    }

    fun close() {
        val owner = project ?: return
        sessions.remove(owner.id)?.job?.cancel()
        selected.value = null
    }

    private fun launchShell(directory: String): Process {
        val root = File(context.filesDir, "runtime/rootfs")
        require(root.isDirectory) { "请等待运行时就绪" }
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val native = context.applicationInfo.nativeLibraryDir
        val manifest = RuntimeManifest.load(context)
        val argv = AgentHostLaunch.prootArgv(native, root, tmp.path, manifest,
            extraEnv = mapOf("TERM" to "dumb", "HISTFILE" to "/dev/null", "PS1" to "\\w > "),
            guestArgv = listOf("/usr/bin/python3", "-I", "-u", "-c", BRIDGE, directory))
        val builder = ProcessBuilder(argv).directory(context.filesDir).redirectErrorStream(true)
        builder.environment().apply {
            clear()
            putAll(AgentHostLaunch.hostEnv(manifest, root, tmp.path, native))
        }
        return builder.start()
    }

    // 行模式交互，终端驱动负责回显、控制字符和前台进程组。
    private companion object {
        const val BRIDGE = """
import os, pty, select, sys, termios
os.chdir(sys.argv[1])
pid, master = pty.fork()
if pid == 0:
    termios.tcsetwinsize(0, (32, 120))
    os.execv('/bin/bash', ['bash', '--noprofile', '--norc', '--noediting', '-i'])
try:
    while True:
        ready, _, _ = select.select([0, master], [], [])
        for fd in ready:
            try:
                data = os.read(fd, 8192)
            except OSError:
                sys.exit()
            if not data:
                sys.exit()
            dest = master if fd == 0 else 1
            while data:
                data = data[os.write(dest, data):]
finally:
    os.close(master)
"""
    }
}
