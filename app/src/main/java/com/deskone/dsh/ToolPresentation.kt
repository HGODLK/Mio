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
        fun arg(key: String): String? = args?.optString(key)?.takeIf { it.isNotEmpty() }
        val path = arg("file_path") ?: arg("path")
        val (verb, summary) = when (name) {
            "bash", "pwsh", "terminal" -> "运行" to oneLine(arg("command") ?: arg("description").orEmpty())
            "str_replace_editor" -> when (arg("command")) {
                "view" -> "读取" to path.orEmpty()
                "create" -> "写入" to path.orEmpty()
                else -> "编辑" to path.orEmpty()
            }
            "read" -> "读取" to path.orEmpty()
            "write" -> "写入" to path.orEmpty()
            "edit" -> "编辑" to path.orEmpty()
            "grep" -> "搜索" to listOfNotNull(arg("pattern"), arg("path")).joinToString(" · ")
            "glob" -> "搜索" to arg("pattern").orEmpty()
            "web_search" -> "搜索网页" to arg("query").orEmpty()
            "web_fetch" -> "打开网页" to arg("url").orEmpty().removePrefix("https://").removePrefix("http://")
            "todo_write" -> "更新计划" to args?.optJSONArray("todos")?.let { "${it.length()} 项" }.orEmpty()
            "read_image" -> "查看图片" to path.orEmpty()
            "present" -> "整理文件" to path.orEmpty()
            "" -> "调用工具" to ""
            else -> name to (arg("command") ?: arg("file_path") ?: arg("path") ?: arg("pattern") ?: arg("query") ?: arg("url") ?: arg("description") ?: arg("prompt") ?: arg("name").orEmpty())
        }
        val diff = diffFor(name, args, path)
        return DshToolPresentation(verb, summary, path, diff?.added, diff?.deleted, diff)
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
        return LineDiff.compute(path ?: "file", old.orEmpty(), new.orEmpty())
    }

    private fun oneLine(text: String): String = text.trim().replace(Regex("""\s+"""), " ").take(160)
}