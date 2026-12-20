package com.deskone.ui.chat

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.Project
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallStatus
import com.deskone.core.model.legacyMessageBlocks

/** 从真实工具成功结果或助手正文中的有效本地路径提取交付候选；是否真实存在由工作区再校验。 */
object DeliveryFiles {
    // 整段匹配绝对路径，避免把不属于工作区的路径截成相对路径。
    private val pathRegex = Regex("""(?:[a-zA-Z]+://[^\s)`]+|`/[^\n`]+`|(?<=\()/[^)\n]+(?=\))|/[A-Za-z0-9._\-\u4e00-\u9fff/]+|[A-Za-z0-9._\-\u4e00-\u9fff]+/[A-Za-z0-9._\-\u4e00-\u9fff/]+)""")
    private val ignoredSegments = setOf(".git", "node_modules", "build", ".cache", ".gradle", ".venv", "__pycache__", "dist", "target", "tmp")
    private val deliverableExt = setOf(
        "md", "markdown", "txt", "csv", "tsv", "json", "yaml", "yml", "xml",
        "pdf", "docx", "doc", "xlsx", "xls", "pptx", "ppt",
        "png", "jpg", "jpeg", "webp", "gif", "svg",
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "html", "css", "sh", "c", "cpp", "h", "hpp", "go", "rs",
        "zip", "tar", "gz", "7z",
    )

    fun candidates(message: ChatMessage, project: Project?): List<String> {
        if (message.role != MessageRole.ASSISTANT) return emptyList()
        val out = LinkedHashSet<String>()
        val blocks = if (message.blocks.isNotEmpty()) message.blocks else legacyMessageBlocks(message)
        blocks.filterIsInstance<ToolCallBlock>().forEach { block ->
            val tool = block.tool
            if (tool.status != ToolCallStatus.SUCCESS) return@forEach
            val path = tool.targetPath ?: runCatching {
                val args = org.json.JSONObject(tool.argumentsJson)
                args.optString("file_path").ifBlank { args.optString("path") }
            }.getOrNull()
            if (!path.isNullOrBlank() && tool.name.lowercase() in setOf("write", "edit", "create_file", "write_file", "edit_file", "present")) {
                normalize(path, project)?.let { out += it }
            }
        }
        val text = blocks.filterIsInstance<TextBlock>().joinToString("\n") { it.text }.ifBlank { message.content }
        pathRegex.findAll(text).forEach { match ->
            normalize(match.value.trimEnd('.', ',', ';', ':', '，', '。', '；', '：', ')', '）', ']', '】', '`'), project)?.let { out += it }
        }
        return out.toList()
    }

    fun normalize(raw: String, project: Project?): String? {
        var path = raw.trim().trim('`', '"', '\'', '<', '>').replace('\\', '/')
        if (path.isEmpty() || path.contains("://")) return null
        val download = PhoneDownload.relative(path)
        if (download != null) {
            return if (download.substringAfterLast('.', "").lowercase() in deliverableExt) "/sdcard/Download/$download" else null
        }
        val guest = project?.guestPath?.trimEnd('/')
        if (guest != null && path.startsWith("$guest/")) path = path.removePrefix("$guest/")
        else if (path.startsWith("/root/workspace/")) path = path.removePrefix("/root/workspace/")
        else if (path.startsWith("/root/workspaces/")) {
            val rest = path.removePrefix("/root/workspaces/")
            val id = rest.substringBefore('/', "")
            val workspace = project?.id
            if (workspace == null || id != workspace.substringAfter("workspace-", workspace)) return null
            path = rest.substringAfter('/', "")
        } else if (path.startsWith("/")) return null
        path = path.trimStart('/').replace(Regex("/{2,}"), "/")
        if (path.isEmpty() || path.startsWith("../") || "/../" in path || path == "..") return null
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it in ignoredSegments }) return null
        if (segments.last().startsWith(".")) return null
        val ext = segments.last().substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return null
        // 只把明确的交付物列成卡片；Markdown 正文里的普通目录路径不当作文件。
        if (ext !in deliverableExt && !com.deskone.data.workspace.OfficeFileTypes.isOffice(path)) return null
        return path
    }
}
