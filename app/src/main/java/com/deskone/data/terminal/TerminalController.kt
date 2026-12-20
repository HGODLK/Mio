package com.deskone.data.terminal

import android.content.Context
import com.deskone.core.model.Project
import com.deskone.data.workspace.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

data class TerminalUiState(
    val projectId: String = "",
    val output: String = "",
    val displayCwd: String = "",
    val running: Boolean = false,
    val history: List<String> = emptyList(),
)

/** 真实调用系统 /system/bin/sh 的轻量终端，并把工作目录限制在当前工作区内。 */
class TerminalController(
    private val workspaceRepository: WorkspaceRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(TerminalUiState())
    val state: StateFlow<TerminalUiState> = _state.asStateFlow()
    private var selected: Project? = null
    private var root: File = File(".")
    private var rootLabel: String = "工作区"
    private var cwd: File = root

    private data class Console(val cwd: File, val state: TerminalUiState)
    private val parked = mutableMapOf<String, Console>()

    fun setProject(project: Project) {
        val previous = _state.value
        if (previous.projectId == project.id && selected?.guestPath == project.guestPath && selected != null) return
        selected = null
        if (previous.projectId.isNotBlank()) parked[previous.projectId] = Console(cwd, previous)
        root = runCatching { workspaceRepository.root(project).canonicalFile }.getOrElse {
            _state.value = TerminalUiState(projectId = project.id, output = "设备目录不可用，请检查存储设备和权限")
            return
        }
        selected = project
        rootLabel = project.name.ifBlank { "工作区" }
        val saved = parked.remove(project.id)
        cwd = saved?.cwd?.let { resolveInsideRoot(it.path) }?.takeIf { it.isDirectory } ?: root
        _state.value = (saved?.state ?: TerminalUiState(projectId = project.id)).copy(displayCwd = formatDisplayCwd(cwd))
    }

    fun clear() {
        _state.update { it.copy(output = "") }
    }

    fun run(command: String) {
        val project = selected ?: return
        if (runCatching { workspaceRepository.root(project).canonicalFile }.getOrNull() != root) {
            _state.update { it.copy(output = "工作区目录不可用，请重新选择工作区") }
            return
        }
        val trimmed = command.trim()
        if (trimmed.isEmpty() || _state.value.running) return
        if (trimmed == "clear") {
            clear(); return
        }
        _state.update { it.copy(running = true, history = (it.history + trimmed).takeLast(40)) }
        val owner = _state.value.projectId
        val directory = cwd
        scope.launch {
            append("$ ${_state.value.displayCwd} $ $trimmed\n")
            if (trimmed.startsWith("cd ") || trimmed == "cd") {
                handleCd(trimmed.removePrefix("cd").trim())
                _state.update { it.copy(running = false) }
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching { execute(trimmed, directory) }.getOrElse { "命令执行失败：${it.message}\n" }
            }
            fun finish(state: TerminalUiState) = state.copy(
                output = (state.output + result).takeLast(120_000), running = false,
            )
            if (_state.value.projectId == owner) _state.update(::finish)
            else parked[owner]?.let { parked[owner] = it.copy(state = finish(it.state)) }
        }
    }

    private fun handleCd(argument: String) {
        val target = resolveInsideRoot(argument.ifBlank { root.path })
        if (target == null || !target.isDirectory) {
            append("cd: 无法进入该目录（仅允许当前工作区内路径）\n")
            return
        }
        cwd = target
        val shown = formatDisplayCwd(cwd)
        _state.update { it.copy(displayCwd = shown) }
        append("$shown\n")
    }

    /** 把物理路径收成工作区逻辑路径，不把 Android 私有目录裸露到终端标题栏。 */
    private fun formatDisplayCwd(dir: File): String {
        val rootPath = root.path
        val path = dir.path
        if (path == rootPath) return rootLabel
        val relative = path.removePrefix(rootPath).trimStart(File.separatorChar, '/')
        return if (relative.isEmpty()) rootLabel else "$rootLabel/$relative"
    }

    private fun resolveInsideRoot(raw: String): File? {
        val candidate = File(raw).let { if (it.isAbsolute) it else File(cwd, raw) }.canonicalFile
        return candidate.takeIf { it.path == root.path || it.path.startsWith(root.path + File.separator) }
    }

    private fun execute(command: String, directory: File): String {
        val process = runCatching {
            ProcessBuilder("/system/bin/sh", "-c", command)
                .directory(directory)
                .redirectErrorStream(true)
                .start()
        }.getOrElse { return "启动 shell 失败：${it.message}\n" }
        val outcome = kotlinx.coroutines.runBlocking {
            withTimeoutOrNull(30_000L) {
                val output = process.inputStream.bufferedReader().use { reader ->
                    buildString {
                        val buffer = CharArray(2048)
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            append(buffer, 0, count)
                            if (length > 160_000) delete(0, length - 120_000)
                        }
                    }
                }
                val code = process.waitFor()
                output to code
            }
        }
        return if (outcome == null) {
            process.destroyForcibly()
            "命令超时（30 秒），已终止。\n"
        } else {
            val text = outcome.first.takeIf { it.isNotBlank() } ?: "（无输出）\n"
            "$text[exit ${outcome.second}]\n"
        }
    }

    private fun append(text: String) {
        _state.update { current ->
            val merged = (current.output + text).takeLast(120_000)
            current.copy(output = merged)
        }
    }
}