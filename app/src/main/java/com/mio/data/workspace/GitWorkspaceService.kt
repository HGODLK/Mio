package com.mio.data.workspace

import com.mio.core.model.FileDiff
import com.mio.core.model.GitChangeSet
import com.mio.core.model.GitFileChange
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import java.io.File

/** 基于 JGit 的本地工作区仓库服务，操作的是应用私有目录中真实存在的 Git 仓库。 */
class GitWorkspaceService(private val root: File) {
    private val gitDir = File(root, ".git")

    val isRepository: Boolean get() = gitDir.isDirectory

    fun initializeIfNeeded(message: String = "初始化工作区"): Boolean {
        if (isRepository) return false
        root.mkdirs()
        Git.init().setDirectory(root).call().use { git ->
            git.add().addFilepattern(".").call()
            git.add().setUpdate(true).addFilepattern(".").call()
            git.commit()
                .setMessage(message)
                .setAuthor(PersonIdent("DeskOne", "deskone@local"))
                .setCommitter(PersonIdent("DeskOne", "deskone@local"))
                .call()
            if (git.repository.branch != "main") {
                runCatching { git.branchRename().setNewName("main").call() }
            }
        }
        return true
    }

    fun refresh(): GitChangeSet {
        if (!isRepository) return GitChangeSet(isRepository = false)
        val repo = openRepository()
        repo.use {
            val git = Git(repo)
            val branch = repo.branch ?: "detached"
            val headId = repo.resolve("HEAD")
            var short = ""
            var subject = ""
            if (headId != null) {
                RevWalk(repo).use { walk ->
                    val commit = walk.parseCommit(headId)
                    short = commit.name.take(7)
                    subject = commit.shortMessage.orEmpty()
                }
            }
            val status = git.status().call()
            val statuses = linkedMapOf<String, Char>()
            status.missing.forEach { statuses[it] = 'D' }
            status.removed.forEach { statuses[it] = 'D' }
            status.added.forEach { statuses[it] = 'A' }
            status.untracked.forEach { statuses[it] = 'A' }
            status.modified.forEach { statuses[it] = 'M' }
            status.changed.forEach { statuses[it] = 'M' }
            status.conflicting.forEach { statuses[it] = 'U' }

            val changes = statuses.toSortedMap().map { (path, code) ->
                val newFile = File(root, path)
                val skip = isBinaryPath(path) || newFile.length() > 2_000_000L ||
                    newFile.canonicalFile != File(root.canonicalFile, path) || java.nio.file.Files.isSymbolicLink(newFile.toPath())
                val oldObject = if (skip || headId == null) null else repo.resolve("HEAD:$path")?.let { repo.open(it) }
                val oversized = (oldObject?.size ?: 0) > 2_000_000L
                val oldBytes = if (oversized) null else oldObject?.bytes
                val newBytes = if (!skip && !oversized && newFile.isFile) newFile.readBytes() else null
                val binary = skip || oversized || isBinary(oldBytes) || isBinary(newBytes)
                val diff = if (binary) {
                    FileDiff(path, emptyList(), 0, 0, isBinary = true)
                } else {
                    LineDiff.compute(
                        path = path,
                        oldText = oldBytes?.toString(Charsets.UTF_8).orEmpty(),
                        newText = newBytes?.toString(Charsets.UTF_8).orEmpty(),
                    )
                }
                GitFileChange(path, code, diff.added, diff.deleted, diff)
            }
            return GitChangeSet(branch = branch, headShort = short, headSubject = subject, files = changes, isRepository = true)
        }
    }

    fun commitAll(message: String, stagedOnly: Boolean = false): String {
        require(isRepository) { "当前工作区不是 Git 仓库" }
        require(message.isNotBlank()) { "提交说明不能为空" }
        openRepository().use { repo ->
            Git(repo).use { git ->
                check(git.status().call().conflicting.isEmpty()) { "还有未解决的冲突" }
                if (!stagedOnly) {
                    git.add().addFilepattern(".").call()
                    git.add().setUpdate(true).addFilepattern(".").call()
                }
                val status = git.status().call()
                check(status.added.isNotEmpty() || status.changed.isNotEmpty() || status.removed.isNotEmpty()) { "没有已暂存的更改" }
                val commit = git.commit()
                    .setMessage(message.trim())
                    .setAuthor(PersonIdent("DeskOne", "deskone@local"))
                    .setCommitter(PersonIdent("DeskOne", "deskone@local"))
                    .call()
                return commit.name.take(7)
            }
        }
    }

    fun headText(path: String): String? {
        if (!isRepository) return null
        return openRepository().use { readHeadBytes(it, path)?.toString(Charsets.UTF_8) }
    }

    private fun openRepository(): Repository = FileRepositoryBuilder()
        .setGitDir(gitDir)
        .setWorkTree(root)
        .setMustExist(true)
        .build()

    private fun readHeadBytes(repo: Repository, path: String): ByteArray? {
        val id = repo.resolve("HEAD:$path") ?: return null
        return runCatching { repo.open(id).openStream().use { it.readBytes() } }.getOrNull()
    }

    private fun isBinary(bytes: ByteArray?): Boolean {
        if (bytes == null) return false
        val limit = minOf(bytes.size, 4096)
        for (i in 0 until limit) if (bytes[i] == 0.toByte()) return true
        return false
    }

    private fun isBinaryPath(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in
        setOf("xlsx", "xls", "docx", "doc", "pdf", "png", "jpg", "jpeg", "gif", "webp", "zip", "apk", "jar", "so", "dex")
}