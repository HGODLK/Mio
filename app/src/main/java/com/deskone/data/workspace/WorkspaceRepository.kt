package com.deskone.data.workspace

import android.content.Context
import com.deskone.core.model.FileDiff
import com.deskone.core.model.GitChangeSet
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceFile
import java.io.File
import java.security.MessageDigest

/** 工作区文件系统入口。所有路径都限制在应用私有工作区目录内。 */
class WorkspaceRepository(context: Context) {
    private val baseDir = File(context.filesDir, "workspaces")

    val projects: List<Project> = listOf(
        Project("deskone-demo", "DeskOne 示例工作区", "deskone-demo"),
        Project("scratchpad", "草稿纸", "scratchpad"),
    )

    fun ensureWorkspaces(): List<Project> {
        projects.forEach { project ->
            val root = root(project)
            if (!File(root, ".git").isDirectory) {
                if (project.id == "deskone-demo") SampleWorkspaceFactory.populateDemo(root)
                else SampleWorkspaceFactory.populateScratchpad(root)
                val created = GitWorkspaceService(root).initializeIfNeeded("初始化 ${project.name}")
                if (created && project.id == "deskone-demo") SampleWorkspaceFactory.applyDemoEdits(root)
            }
        }
        return projects
    }

    fun root(project: Project): File = File(baseDir, project.relativePath)

    fun listFiles(project: Project): List<WorkspaceFile> {
        val root = root(project)
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "build" }
            .filter { it.isFile }
            .map { file ->
                WorkspaceFile(
                    relativePath = file.relativeTo(root).invariantSeparatorsPath,
                    isDirectory = false,
                    sizeBytes = file.length(),
                    editable = isTextPath(file.name),
                )
            }
            .sortedBy { it.relativePath.lowercase() }
            .toList()
    }

    fun readText(project: Project, path: String): String {
        val file = safeFile(project, path)
        if (!file.isFile) error("文件不存在：$path")
        if (file.length() > 2_000_000L) error("文件过大，无法在轻量编辑器中打开")
        return file.readText()
    }

    fun writeText(project: Project, path: String, content: String): File {
        val file = safeFile(project, path)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return file
    }

    fun officeDocument(project: Project, path: String): OfficeDocument {
        val file = safeFile(project, path)
        if (!file.isFile) return OfficeDocument.Unsupported(path, "文件不存在")
        return runCatching { OfficeParser.parse(file) }
            .getOrElse { OfficeDocument.Unsupported(file.name, "解析失败：${it.message ?: "格式不兼容"}") }
    }

    fun changes(project: Project): GitChangeSet = GitWorkspaceService(root(project)).refresh()

    fun diffFor(project: Project, path: String): FileDiff? =
        changes(project).files.firstOrNull { it.path == path }?.diff

    fun headText(project: Project, path: String): String? = GitWorkspaceService(root(project)).headText(path)

    fun commitAll(project: Project, message: String): String = GitWorkspaceService(root(project)).commitAll(message)

    fun initializeEmptyGitIfNeeded(project: Project) {
        GitWorkspaceService(root(project)).initializeIfNeeded("初始化 ${project.name}")
    }

    fun safeFile(project: Project, path: String): File {
        val root = root(project).canonicalFile
        val target = File(root, path).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) { "非法工作区路径" }
        return target
    }

    fun isTextPath(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in TEXT_EXTENSIONS ||
        File(path).name.lowercase() in setOf("readme", "license", ".gitignore", "dockerfile", "makefile")

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        val TEXT_EXTENSIONS = setOf(
            "kt", "kts", "java", "xml", "json", "md", "markdown", "txt", "html", "htm", "css", "js", "ts",
            "csv", "tsv", "yml", "yaml", "gradle", "properties", "sh", "py", "c", "h", "cpp", "hpp",
            "sql", "toml", "ini", "conf", "log",
        )
    }
}