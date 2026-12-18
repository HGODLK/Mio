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
    private var root: File = File(".")
    private var cwd: File = root

    fun setProject(project: Project) {
        root = workspaceRepository.root(project).canonicalFile
        cwd = root
        _state.value = TerminalUiState(
            output = "DeskOne 轻量终端\n工作目录：$root\n输入命令并回车执行，cd 仅限当前工作区。\n",
            displayCwd = root.path,
        )
    }

    fun clear() {
        _state.update { it.copy(output = "") }
    }

    fun run(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty() || _state.value.running) return
        if (trimmed == "clear") {
            clear(); return
        }
        _state.update { it.copy(running = true, history = (it.history + trimmed).takeLast(40)) }
        scope.launch {
            append("$ ${_state.value.displayCwd} $ $trimmed\n")
            if (trimmed.startsWith("cd ") || trimmed == "cd") {
                handleCd(trimmed.removePrefix("cd").trim())
                _state.update { it.copy(running = false) }
                return@launch
            }
            val result = withContext(Dispatchers.IO) { execute(trimmed) }
            append(result)
            _state.update { it.copy(running = false) }
        }
    }

    private fun handleCd(argument: String) {
        val target = resolveInsideRoot(argument.ifBlank { root.path })
        if (target == null || !target.isDirectory) {
            append("cd: 无法进入该目录（仅允许当前工作区内路径）\n")
            return
        }
        cwd = target
        _state.update { it.copy(displayCwd = cwd.path) }
        append("${cwd.path}\n")
    }

    private fun resolveInsideRoot(raw: String): File? {
        val candidate = File(raw).let { if (it.isAbsolute) it else File(cwd, raw) }.canonicalFile
        return candidate.takeIf { it.path == root.path || it.path.startsWith(root.path + File.separator) }
    }

    private fun execute(command: String): String {
        val process = runCatching {
            ProcessBuilder("/system/bin/sh", "-c", command)
                .directory(cwd)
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