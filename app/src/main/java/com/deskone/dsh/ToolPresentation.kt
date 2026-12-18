// Modified for DeskOne: 从 dsh-go 5f65097 的 ToolPresenter 抽出，仅服务于外部 Agent 事件展示。
package com.deskone.dsh

import com.deskone.core.model.FileDiff
import com.deskone.data.workspace.LineDiff
import org.json.JSONObject

data class DshToolPresentation(
    val verb: String,
    val summary: String,
    val targetPath: String?,
    val addedLines: Int?,
    val removedLines: Int?,
    val diff: FileDiff?,
)

/** 上游 tool_view.dart 的工具名与参数映射，供会话界面复用。 */
object DshToolPresenter {
    fun describe(name: String, argumentsJson: String): DshToolPresentation {
        val args = runCatching { JSONObject(argumentsJson) }.getOrNull()
        val effective = effectiveName(name, args)
        fun arg(key: String): String? = args?.optString(key)?.takeIf { it.isNotEmpty() }
        val path = arg("file_path") ?: arg("path")
        val command = arg("command") ?: arg("cmd") ?: arg("description").orEmpty()
        val (verb, summary) = when (effective) {
            "bash", "pwsh", "terminal", "shell", "exec", "execute", "run" -> "运行命令" to oneLine(command)
            "python", "python3" -> "运行 Python" to oneLine(command)
            "str_replace_editor" -> when (arg("command")) {
                "view" -> "读取文件" to path.orEmpty()
                "create" -> "创建/写入文件" to path.orEmpty()
                else -> "编辑文件" to path.orEmpty()
            }
            "read", "read_file", "view_file" -> "读取文件" to path.orEmpty()
            "write", "write_file", "create_file", "create" -> "创建/写入文件" to path.orEmpty()
            "edit", "edit_file", "patch", "apply_patch" -> "编辑文件" to path.orEmpty()
            "delete", "delete_file", "remove_file", "remove" -> "删除文件" to path.orEmpty()
            "grep", "search", "search_files", "find_files" -> "搜索" to listOfNotNull(arg("pattern") ?: arg("query"), arg("path")).joinToString(" · ")
            "glob", "find" -> "搜索文件" to arg("pattern").orEmpty()
            "list_dir", "list_directory", "ls" -> "查看目录" to (arg("path") ?: arg("directory") ?: ".")
            "web_search" -> "搜索网页" to arg("query").orEmpty()
            "web_fetch", "fetch", "open_url" -> "打开网页" to arg("url").orEmpty().removePrefix("https://").removePrefix("http://")
            "todo_write" -> "更新计划" to args?.optJSONArray("todos")?.let { "${it.length()} 项" }.orEmpty()
            "read_image", "view_image" -> "查看图片" to path.orEmpty()
            "present" -> "交付文件" to path.orEmpty()
            "git", "git_status", "git_diff", "git_commit" -> "Git 操作" to oneLine(command.ifBlank { arg("description").orEmpty() })
            "" -> "调用工具" to ""
            "other", "tool", "unknown" -> "调用工具" to oneLine(command.ifBlank { arg("description").orEmpty() })
            else -> effective to oneLine(arg("command") ?: arg("file_path") ?: arg("path") ?: arg("pattern") ?: arg("query") ?: arg("url") ?: arg("description") ?: arg("prompt") ?: arg("name").orEmpty())
        }
        val diff = diffFor(effective, args, path)
        return DshToolPresentation(verb, summary, path, diff?.added, diff?.deleted, diff)
    }

    /** 旧记录或未归一事件里的 other 仍按真实参数识别，不再把命令显示成 other。 */
    private fun effectiveName(name: String, args: JSONObject?): String {
        if (args == null) return name
        val generic = name.isBlank() || name.lowercase() in setOf("other", "tool", "unknown", "default")
        if (!generic) return name
        val path = args.optString("file_path").ifEmpty { args.optString("path") }
        return when {
            args.has("command") || args.has("cmd") -> if (args.optString("command").contains("python")) "python" else "bash"
            path.isNotEmpty() && (args.has("old_string") || args.has("old_text") || args.has("new_string")) -> "edit"
            path.isNotEmpty() && args.has("content") -> "write"
            path.isNotEmpty() -> "read"
            args.has("pattern") -> "grep"
            args.has("query") -> "web_search"
            args.has("url") -> "web_fetch"
            else -> name
        }
    }

    private fun diffFor(name: String, args: JSONObject?, path: String?): FileDiff? {
        if (args == null) return null
        val old: String?
        val new: String?
        when (name) {
            "edit" -> { old = args.optString("old_string"); new = args.optString("new_string") }
            "write" -> { old = ""; new = args.optString("content") }
            "str_replace_editor" -> when (args.optString("command")) {
                "str_replace" -> { old = args.optString("old_str"); new = args.optString("new_str") }
                "create" -> { old = ""; new = args.optString("file_text") }
                else -> return null
            }
            else -> return null
        }
        if (old.orEmpty().length + new.orEmpty().length > 240_000) return null
        return LineDiff.compute(path ?: "file", old.orEmpty(), new.orEmpty())
    }

    private fun oneLine(text: String): String = text.trim().replace(Regex("""\s+"""), " ").take(160)
}
