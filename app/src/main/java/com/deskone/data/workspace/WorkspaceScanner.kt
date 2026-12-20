package com.deskone.data.workspace

import com.deskone.core.model.WorkspaceFile
import java.io.File
import java.nio.file.Files

/** 工作区安全遍历纯逻辑：包含根目录本身、跳过构建产物、不跟随符号链接、限制条目数。 */
object WorkspaceScanner {
    const val MAX_SCAN_ENTRIES = 6000
    val SKIP_DIRS = setOf(".git", "node_modules", "build", ".dsh", ".gradle", ".venv", "__pycache__", ".cache", "dist", "target")
    val TEXT_EXTENSIONS = setOf(
        "kt", "kts", "java", "xml", "json", "md", "markdown", "txt", "html", "htm", "css", "js", "ts",
        "csv", "tsv", "yml", "yaml", "gradle", "properties", "sh", "py", "c", "h", "cpp", "hpp",
        "sql", "toml", "ini", "conf", "log", "asm", "s", "clj", "cljs", "cljc", "edn", "cs", "dart",
        "erl", "hrl", "ex", "exs", "go", "groovy", "hs", "lhs", "jl", "jsx", "lua", "m", "mm", "php",
        "pl", "pm", "ps1", "r", "rb", "rs", "scala", "scss", "sass", "swift", "tsx", "vue", "bash", "zsh",
        "gradlew", "cc", "cxx", "hxx", "mjs", "cjs", "bat", "cmd", "pyi", "jsonl", "svg", "env", "mk",
    )
    private val SPECIAL_TEXT = setOf("readme", "license", ".gitignore", "dockerfile", "makefile")

    // 扩展名只用于目录提示。打开文件时严格校验 UTF-8，避免误存为损坏的文本。
    internal fun decodeText(bytes: ByteArray): String? {
        if (bytes.any { it.toInt() in 0..8 || it.toInt() in 14..26 }) return null
        return try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    fun isTextPath(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in TEXT_EXTENSIONS ||
        File(path).name.lowercase() in SPECIAL_TEXT

    fun scan(rootInput: File, maxEntries: Int = MAX_SCAN_ENTRIES): List<WorkspaceFile> {
        val root = runCatching { rootInput.canonicalFile }.getOrNull() ?: return emptyList()
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<WorkspaceFile>()
        val pending = ArrayDeque<Pair<File, String>>()
        pending.add(root to "")
        while (pending.isNotEmpty() && out.size < maxEntries) {
            val (dir, prefix) = pending.removeLast()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))) {
                if (out.size >= maxEntries) break
                val name = child.name
                val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                val link = runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)
                val canonical = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!inside(root, canonical)) continue
                if (child.isDirectory) {
                    if (name in SKIP_DIRS || link) continue
                    out += WorkspaceFile(relative, true, 0L, false, child.lastModified())
                    pending.add(child to relative)
                } else if (child.isFile && !link) {
                    out += WorkspaceFile(relative, false, child.length(), isTextPath(name), child.lastModified())
                }
            }
        }
        return out.sortedWith(compareBy<WorkspaceFile>({ !it.isDirectory }, { it.relativePath.lowercase() }))
    }

    fun listChildren(rootInput: File, relativeDir: String = ""): List<WorkspaceFile> {
        val root = runCatching { rootInput.canonicalFile }.getOrNull() ?: return emptyList()
        val dir = if (relativeDir.isBlank()) root else outside(root, relativeDir) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        return children.mapNotNull { child ->
            val name = child.name
            val relative = if (relativeDir.isBlank()) name else "$relativeDir/$name"
            val link = runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)
            val canonical = runCatching { child.canonicalFile }.getOrNull() ?: return@mapNotNull null
            if (!inside(root, canonical)) return@mapNotNull null
            when {
                child.isDirectory && name != ".git" && !link -> WorkspaceFile(
                    relative, true, 0L, false, child.lastModified(),
                    childCount = runCatching { child.list()?.size ?: 0 }.getOrDefault(0),
                )
                child.isFile && !link -> WorkspaceFile(relative, false, child.length(), isTextPath(name), child.lastModified())
                else -> null
            }
        }.sortedWith(compareBy<WorkspaceFile>({ !it.isDirectory }, { it.relativePath.lowercase() }))
    }

    /** 返回 root 内经过 canonical 检查的路径；越界或符号链接外逃返回 null。 */
    fun outside(root: File, relative: String): File? {
        val target = runCatching { File(root, relative).canonicalFile }.getOrNull() ?: return null
        return target.takeIf { inside(root, it) }
    }

    private fun inside(root: File, target: File): Boolean =
        target.path == root.path || target.path.startsWith(root.path + File.separator)
}
