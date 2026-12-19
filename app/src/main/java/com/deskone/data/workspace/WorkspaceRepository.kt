package com.deskone.data.workspace

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.deskone.core.model.FileDiff
import com.deskone.core.model.GitChangeSet
import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.Project
import com.deskone.core.model.WorkspaceStorageKind
import com.deskone.core.model.WorkspaceFile
import com.deskone.engine.files.GuestFiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.UUID

/** 工作区文件系统入口；默认工作区直接映射 rootfs，外部 SAF 目录使用 rootfs 内真实工作副本。 */
class WorkspaceRepository(private val context: Context) {
    private val baseDir = File(context.filesDir, "workspaces")
    private val rootfs get() = GuestFiles.rootfs(context)
    private val prefs = context.getSharedPreferences("deskone_workspaces", Context.MODE_PRIVATE)
    private var cached: List<Project>? = null

    val projects: List<Project> get() = cached ?: loadProjects().also { cached = it }

    private fun defaultProject() = Project("root-workspace", prefs.getString("default_name", null) ?: "工作区", "/root/workspace", guestPath = "/root/workspace", locationLabel = "/root/workspace")

    private fun loadProjects(): List<Project> {
        val raw = prefs.getString(KEY_PROJECTS, null)
        val saved = if (raw.isNullOrBlank()) emptyList() else runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                val guest = item.optString("guestPath")
                if (id.isBlank() || guest.isBlank() || id == DEFAULT_ID) return@mapNotNull null
                Project(
                    id = id, name = item.optString("name").ifBlank { "外部目录" }, relativePath = guest,
                    guestPath = guest,
                    storageKind = runCatching { WorkspaceStorageKind.valueOf(item.optString("storageKind")) }.getOrDefault(WorkspaceStorageKind.SAF_WORKING_COPY),
                    sourceTreeUri = item.optString("sourceTreeUri").ifBlank { null },
                    locationLabel = item.optString("locationLabel").ifBlank { guest },
                )
            }
        }.getOrDefault(emptyList())
        return listOf(defaultProject()) + saved
    }

    private fun persist(projects: List<Project>) {
        cached = listOf(defaultProject()) + projects.filter { it.id != DEFAULT_ID }
        prefs.edit().putString(KEY_PROJECTS, JSONArray().apply {
            cached!!.filter { it.id != DEFAULT_ID }.forEach { project ->
                put(JSONObject().put("id", project.id).put("name", project.name).put("guestPath", project.guestPath)
                    .put("storageKind", project.storageKind.name).put("sourceTreeUri", project.sourceTreeUri ?: "")
                    .put("locationLabel", project.locationLabel))
            }
        }.toString()).apply()
    }

    fun addLocalWorkspace(name: String): Project {
        require(name.isNotBlank() && projects.none { it.name == name.trim() }) { "请输入不同的工作区名称" }
        val id = "local-" + UUID.randomUUID().toString().take(12)
        val guest = "/root/workspaces/$id"
        val project = Project(id, name.trim(), guest, guestPath = guest,
            storageKind = WorkspaceStorageKind.LOCAL, locationLabel = guest)
        val directory = root(project)
        check(directory.canonicalFile.toPath().startsWith(rootfs.canonicalFile.toPath()) && directory.mkdirs()) {
            "无法创建工作区目录，请检查运行环境"
        }
        persist(projects + project)
        return project
    }

    /** 新建外部目录工作副本；源目录只通过 SAF 授权访问，运行时 cwd 是 rootfs 内的真实目录。 */
    fun addExternalWorkspace(displayName: String, treeUri: Uri): Project {
        val id = "workspace-${UUID.randomUUID().toString().take(8)}"
        val guestPath = "/root/workspaces/$id"
        val kind = storageDescription(treeUri)
        val project = Project(
            id = id, name = displayName.trim().ifBlank { "外部目录" }, relativePath = guestPath, guestPath = guestPath,
            storageKind = WorkspaceStorageKind.SAF_WORKING_COPY, sourceTreeUri = treeUri.toString(),
            locationLabel = kind,
        )
        root(project).mkdirs()
        persist(projects + project)
        return project
    }

    fun renameWorkspace(id: String, name: String): List<Project> {
        if (name.isBlank()) return projects
        if (id == DEFAULT_ID) prefs.edit().putString("default_name", name.trim()).apply()
        persist(projects.map { if (it.id == id) it.copy(name = name.trim()) else it })
        return projects
    }

    /** 只移除记录，不删除外部原目录；工作副本留在 rootfs 以免误删尚未同步内容。 */
    fun removeWorkspace(id: String): List<Project> {
        if (id == DEFAULT_ID) return projects
        persist(projects.filterNot { it.id == id })
        return projects
    }

    private fun storageDescription(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        val volume = docId.substringBefore(':', "")
        val suffix = docId.substringAfter(':', "").let { if (it.isBlank()) "" else "/$it" }
        return when {
            volume.equals("primary", true) -> "内部共享存储$suffix · 工作副本"
            volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> "外接存储（TF/U 盘/硬盘）$suffix · 工作副本"
            volume.isNotBlank() -> "外部目录（$volume）$suffix · 工作副本"
            else -> "系统文件选择器目录 · 工作副本"
        }
    }

    fun ensureWorkspaces(): List<Project> {
        projects.forEach { project -> root(project).mkdirs() }
        return projects
    }

    fun root(project: Project): File {
        val guest = project.guestPath ?: project.relativePath
        if (guest.startsWith("/")) return File(rootfs, guest.removePrefix("/"))
        return File(baseDir, project.relativePath)
    }

    fun listFiles(project: Project): List<WorkspaceFile> {
        val root = runCatching { root(project).canonicalFile }.getOrNull() ?: return emptyList()
        return WorkspaceScanner.scan(root)
    }

    /** 按需读取单层目录；大目录不会在展开前递归扫描。 */
    fun listChildren(project: Project, relativeDir: String = ""): List<WorkspaceFile> {
        val root = runCatching { root(project).canonicalFile }.getOrNull() ?: return emptyList()
        return WorkspaceScanner.listChildren(root, relativeDir)
    }

    private fun inside(root: File, target: File): Boolean {
        val rootPath = root.path
        return target.path == rootPath || target.path.startsWith(rootPath + File.separator)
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

    fun commitAll(project: Project, message: String, stagedOnly: Boolean = false): String = GitWorkspaceService(root(project)).commitAll(message, stagedOnly)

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
        const val KEY_PROJECTS = "projects_v1"
        const val DEFAULT_ID = "root-workspace"
        const val MAX_SCAN_ENTRIES = WorkspaceScanner.MAX_SCAN_ENTRIES
        val SKIP_DIRS = setOf(".git", "node_modules", "build", ".dsh", ".gradle", ".venv", "__pycache__", ".cache", "dist", "target")
        val TEXT_EXTENSIONS = setOf(
            "kt", "kts", "java", "xml", "json", "md", "markdown", "txt", "html", "htm", "css", "js", "ts",
            "csv", "tsv", "yml", "yaml", "gradle", "properties", "sh", "py", "c", "h", "cpp", "hpp",
            "sql", "toml", "ini", "conf", "log",
        )
    }
}
