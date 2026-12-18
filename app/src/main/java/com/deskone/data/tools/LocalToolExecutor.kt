package com.deskone.data.tools

import com.deskone.core.model.FileDiff
import com.deskone.core.model.Project
import com.deskone.data.network.LlmToolCall
import com.deskone.data.network.LlmToolDefinition
import com.deskone.data.workspace.LineDiff
import com.deskone.data.workspace.WorkspaceRepository
import org.json.JSONObject
import java.io.File

data class PreparedTool(
    val call: LlmToolCall,
    val known: Boolean,
    val displayName: String,
    val targetPath: String?,
    val requiresApproval: Boolean,
    val reason: String,
    val diff: FileDiff?,
    val preparedContent: String? = null,
    val error: String? = null,
)

data class ToolExecutionResult(
    val content: String,
    val isError: Boolean,
    val wrotePath: String? = null,
)

/** 真实执行工作区只读与写入工具；写入操作必须先经过 SafetyGate。 */
class LocalToolExecutor(private val repository: WorkspaceRepository) {
    fun definitions(): List<LlmToolDefinition> = listOf(
        LlmToolDefinition(
            name = "list_files",
            description = "列出当前工作区文件，可用 path 前缀筛选目录。",
            parameters = JSONObject()
                .put("type", "object")
                .put("properties", JSONObject().put("path", JSONObject().put("type", "string").put("description", "可选目录前缀")))
                .put("additionalProperties", false),
        ),
        LlmToolDefinition(
            name = "read_file",
            description = "读取当前工作区内的文本文件。",
            parameters = JSONObject()
                .put("type", "object")
                .put("properties", JSONObject().put("path", JSONObject().put("type", "string").put("description", "相对工作区路径")))
                .put("required", org.json.JSONArray().put("path"))
                .put("additionalProperties", false),
        ),
        LlmToolDefinition(
            name = "write_file",
            description = "创建或覆盖当前工作区内的文本文件，执行前会触发用户安全审批。",
            parameters = JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("path", JSONObject().put("type", "string").put("description", "相对工作区路径"))
                    .put("content", JSONObject().put("type", "string").put("description", "完整文件内容")))
                .put("required", org.json.JSONArray().put("path").put("content"))
                .put("additionalProperties", false),
        ),
    )

    fun prepare(call: LlmToolCall, project: Project): PreparedTool {
        val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return PreparedTool(call, false, call.name, null, false, "参数不是合法 JSON", null, error = "工具参数不是合法 JSON")
        return when (call.name) {
            "list_files" -> PreparedTool(call, true, "list_files", args.optString("path").ifBlank { "." }, false, "读取文件列表", null)
            "read_file" -> {
                val path = args.optString("path")
                if (!safeRelative(path)) PreparedTool(call, false, "read_file", path, false, "非法路径", null, error = "非法工作区路径")
                else PreparedTool(call, true, "read_file · $path", path, false, "读取工作区文件", null)
            }
            "write_file" -> {
                val path = args.optString("path")
                if (!safeRelative(path)) {
                    PreparedTool(call, false, "write_file", path, false, "非法路径", null, error = "非法工作区路径")
                } else if (!repository.isTextPath(path)) {
                    PreparedTool(call, false, "write_file · $path", path, false, "不支持写入二进制文件", null, error = "仅允许写入文本文件")
                } else if (args.isNull("content")) {
                    PreparedTool(call, false, "write_file · $path", path, false, "缺少 content", null, error = "write_file 缺少 content")
                } else {
                    val content = args.optString("content")
                    if (content.length > 500_000) {
                        PreparedTool(call, false, "write_file · $path", path, false, "内容过大", null, error = "单次写入不能超过 500000 字符")
                    } else {
                        val file = repository.safeFile(project, path)
                        val old = if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
                        val diff = LineDiff.compute(path, old, content)
                        PreparedTool(
                            call = call,
                            known = true,
                            displayName = "write_file · $path",
                            targetPath = path,
                            requiresApproval = true,
                            reason = "模型请求写入或覆盖工作区文件，需要确认实际 Diff。",
                            diff = diff,
                            preparedContent = content,
                        )
                    }
                }
            }
            else -> PreparedTool(call, false, call.name, null, false, "未知工具", null, error = "未知工具：${call.name}")
        }
    }

    fun execute(prepared: PreparedTool, project: Project): ToolExecutionResult {
        if (!prepared.known || prepared.error != null) return ToolExecutionResult(prepared.error ?: "工具不可用", true)
        val call = prepared.call
        return runCatching {
            when (call.name) {
                "list_files" -> {
                    val prefix = prepared.targetPath.orEmpty().removePrefix("./").trimEnd('/')
                    val files = repository.listFiles(project)
                        .filter { prefix.isEmpty() || prefix == "." || it.relativePath == prefix || it.relativePath.startsWith("$prefix/") }
                        .take(250)
                    val content = files.joinToString("\n") { "${it.relativePath} (${it.sizeBytes} B)" }.ifBlank { "（目录为空）" }
                    ToolExecutionResult(content, false)
                }
                "read_file" -> {
                    val path = prepared.targetPath ?: error("缺少路径")
                    val content = repository.readText(project, path).take(60_000)
                    ToolExecutionResult(content.ifBlank { "（空文件）" }, false)
                }
                "write_file" -> {
                    val path = prepared.targetPath ?: error("缺少路径")
                    val content = prepared.preparedContent ?: error("缺少写入内容")
                    repository.writeText(project, path, content)
                    val diff = prepared.diff
                    ToolExecutionResult(
                        "已写入 $path（+${diff?.added ?: 0} / -${diff?.deleted ?: 0}）",
                        false,
                        wrotePath = path,
                    )
                }
                else -> ToolExecutionResult("未知工具", true)
            }
        }.getOrElse { error -> ToolExecutionResult("执行失败：${error.message ?: "未知错误"}", true) }
    }

    private fun safeRelative(path: String): Boolean {
        if (path.isBlank() || path.startsWith('/') || path.startsWith('\\')) return false
        if (path.split('/', '\\').any { it == ".." }) return false
        return path != ".git" && !path.startsWith(".git/")
    }
}