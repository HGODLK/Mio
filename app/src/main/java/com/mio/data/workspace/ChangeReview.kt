package com.mio.data.workspace

import java.io.File
import java.nio.file.Files
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.HistogramDiff
import org.eclipse.jgit.diff.RawText
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.dircache.DirCache
import org.eclipse.jgit.dircache.DirCacheEditor
import org.eclipse.jgit.dircache.DirCacheEntry
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.treewalk.TreeWalk

/** 一份差异；二进制或过大时只有大小与原因。 */
internal class FileView(val path: ReviewPath, val before: Long?, val after: Long?, val patch: ReviewPatch?, val reason: String?) {
    companion object {
        fun of(path: ReviewPath, before: () -> Long?, after: () -> Long?, load: () -> ReviewPatch): FileView {
            val result = runCatching(load)
            val reason = when (val error = result.exceptionOrNull()) {
                null -> null
                is org.eclipse.jgit.errors.LargeObjectException -> "文件超过 1 MB，不展开内容"
                is IllegalArgumentException -> error.message ?: "无法显示内容"
                else -> throw error
            }
            return FileView(path, before(), after(), result.getOrNull(), reason)
        }
    }
}

internal data class GitGroups(
    val staged: List<String> = emptyList(), val unstaged: List<String> = emptyList(),
    val untracked: List<String> = emptyList(), val conflicts: List<String> = emptyList(),
) { val count get() = (staged + unstaged + untracked + conflicts).distinct().size }

internal const val REVIEW_LIMIT = 1_000_000

internal fun readBlob(repo: Repository, id: org.eclipse.jgit.lib.ObjectId, mode: FileMode): ReviewBlob {
    require(mode == FileMode.REGULAR_FILE || mode == FileMode.EXECUTABLE_FILE) { "暂不支持链接或子模块" }
    return textBlob(repo.open(id, Constants.OBJ_BLOB).getBytes(REVIEW_LIMIT), mode)
}

internal fun textBlob(bytes: ByteArray, mode: FileMode): ReviewBlob {
    require(mode == FileMode.REGULAR_FILE || mode == FileMode.EXECUTABLE_FILE) { "暂不支持链接或子模块" }
    val text = bytes.toString(Charsets.UTF_8)
    require(!RawText.isBinary(bytes) && text.toByteArray().contentEquals(bytes)) { "二进制或非 UTF-8 文件，不展开内容" }
    require(text.count { it == '\n' } <= 30000) { "文件行数过多，不展开内容" }
    return ReviewBlob(text, mode)
}

internal data class ReviewPath(val name: String, val staged: Boolean)
internal data class ReviewBlob(val text: String, val mode: FileMode)
internal data class ChangeBlock(val a: Int, val endA: Int, val b: Int, val endB: Int)

/** 两侧保留精确换行符，避免只暂存一个块时顺带改掉其他行的 CRLF。 */
internal data class ReviewPatch(val path: ReviewPath, val before: ReviewBlob?, val after: ReviewBlob?) {
    private fun lines(blob: ReviewBlob?) = blob?.text.orEmpty().splitToSequence('\n').toList().let { parts ->
        parts.mapIndexedNotNull { index, value ->
            if (index < parts.lastIndex) value + "\n" else value.takeIf { it.isNotEmpty() }
        }
    }
    val left = lines(before)
    val right = lines(after)
    val blocks = HistogramDiff().diff(RawTextComparator.DEFAULT,
        RawText(before?.text.orEmpty().toByteArray()), RawText(after?.text.orEmpty().toByteArray()))
        .map { ChangeBlock(it.beginA, it.endA, it.beginB, it.endB) }

    fun applyBlock(block: ChangeBlock?, reverse: Boolean): ReviewBlob? {
        if (block == null || blocks.size == 1) return if (reverse) before else after
        require(block in blocks && before != null && after != null)
        val text = buildString {
            if (reverse) {
                right.subList(0, block.b).forEach { append(it) }
                left.subList(block.a, block.endA).forEach { append(it) }
                right.subList(block.endB, right.size).forEach { append(it) }
            } else {
                left.subList(0, block.a).forEach { append(it) }
                right.subList(block.b, block.endB).forEach { append(it) }
                left.subList(block.endA, left.size).forEach { append(it) }
            }
        }
        return ReviewBlob(text, if (reverse) after.mode else before.mode)
    }
}

/** 审查只改暂存区，不覆盖工作副本。 */
internal class ChangeReview(private val root: File) {
    private val limit = REVIEW_LIMIT

    val initialized get() = File(root, ".git").isDirectory

    fun initialize() {
        check(root.isDirectory && !File(root, ".git").exists()) { "目录不可用或已有 Git 元数据" }
        Git.init().setDirectory(root).setInitialBranch("main").call().close()
    }

    fun paths(): List<ReviewPath> = Git.open(root).use { git ->
        val s = git.status().call()
        val working = s.modified + s.untracked + s.missing
        val staged = s.added + s.changed + s.removed
        (working - s.conflicting).sorted().map { ReviewPath(it, false) } +
            (staged - s.conflicting).sorted().map { ReviewPath(it, true) }
    }

    fun groups(): GitGroups = Git.open(root).use { git ->
        val s = git.status().call()
        GitGroups((s.added + s.changed + s.removed - s.conflicting).sorted(), (s.modified + s.missing - s.conflicting).sorted(),
            (s.untracked - s.conflicting).sorted(), s.conflicting.sorted())
    }

    fun view(path: ReviewPath): FileView = Git.open(root).use { git ->
        val repo = git.repository
        fun size(id: org.eclipse.jgit.lib.ObjectId?) = id?.let { runCatching { repo.open(it, Constants.OBJ_BLOB).size }.getOrNull() }
        val cached = { size(repo.readDirCache().getEntry(path.name)?.objectId) }
        FileView.of(path, { if (path.staged) size(repo.resolve("HEAD:${path.name}")) else cached() },
            { if (path.staged) cached() else File(root, path.name).takeIf { it.isFile }?.length() }) { load(path) }
    }

    /** 整个文件暂存或取消暂存，也适用于二进制和超大文件。 */
    fun moveFile(path: ReviewPath) = Git.open(root).use { git ->
        if (!path.staged) {
            if (Files.exists(File(root, path.name).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) git.add().addFilepattern(path.name).call()
            else git.rm().setCached(true).addFilepattern(path.name).call()
        } else if (git.repository.resolve(Constants.HEAD) == null) git.rm().setCached(true).addFilepattern(path.name).call()
        else git.reset().addPath(path.name).call()
        Unit
    }

    /** 冲突标记清除后才允许标记为已解决。 */
    fun resolve(name: String) {
        val file = File(root, name)
        if (file.isFile && file.length() <= limit) check(file.useLines { lines -> lines.none { it.startsWith("<<<<<<< ") || it.startsWith(">>>>>>> ") } }) { "文件里还有冲突标记" }
        moveFile(ReviewPath(name, false))
    }

    fun load(path: ReviewPath): ReviewPatch = Git.open(root).use { git ->
        load(git.repository, git.repository.readDirCache(), path)
    }

    private fun load(repo: Repository, index: DirCache, path: ReviewPath): ReviewPatch {
        val name = path.name
        require(name.isNotBlank() && name.split('/').none { it in setOf(".", "..", ".git", "") })
        val entry = index.getEntry(name)
        require(entry == null || entry.stage == 0 && !entry.isSkipWorkTree && !entry.isAssumeValid) { "请先处理索引冲突" }
        fun blob(bytes: ByteArray, mode: FileMode) = textBlob(bytes, mode)
        val cached = entry?.let { blob(repo.open(it.objectId, Constants.OBJ_BLOB).getBytes(limit), it.fileMode) }
        if (path.staged) {
            val head = repo.resolve("HEAD^{tree}")?.let { tree ->
                TreeWalk.forPath(repo, name, tree)?.use {
                    blob(repo.open(it.getObjectId(0), Constants.OBJ_BLOB).getBytes(limit), it.getFileMode(0))
                }
            }
            return ReviewPatch(path, head, cached)
        }
        val file = File(root.canonicalFile, name)
        require(file.absoluteFile == file.canonicalFile && !Files.isSymbolicLink(file.toPath())) { "不能审查符号链接" }
        val disk = if (Files.notExists(file.toPath())) null else {
            require(file.isFile && file.length() <= limit) { "仅支持 1 MB 以内的普通文本文件" }
            val mode = if (repo.config.getBoolean("core", "filemode", true)) {
                if (file.canExecute()) FileMode.EXECUTABLE_FILE else FileMode.REGULAR_FILE
            } else cached?.mode ?: FileMode.REGULAR_FILE
            blob(file.readBytes(), mode)
        }
        return ReviewPatch(path, cached, disk)
    }

    fun updateIndex(review: ReviewPatch, block: ChangeBlock? = null) {
        Git.open(root).use { git ->
            val repo = git.repository
            val index = repo.lockDirCache()
            try {
                check(load(repo, index, review.path) == review) { "文件或暂存区已变动，请刷新后重试" }
                val target = review.applyBlock(block, reverse = review.path.staged)
                val editor = index.editor()
                if (target == null) editor.add(DirCacheEditor.DeletePath(review.path.name))
                else {
                    val id = repo.newObjectInserter().use { writer ->
                        writer.insert(Constants.OBJ_BLOB, target.text.toByteArray()).also { writer.flush() }
                    }
                    editor.add(object : DirCacheEditor.PathEdit(review.path.name) {
                        override fun apply(entry: DirCacheEntry) {
                            entry.fileMode = target.mode
                            entry.setObjectId(id)
                            entry.setLength(0)
                            entry.setLastModified(0L)
                        }
                    })
                }
                check(editor.commit()) { "更新暂存区失败" }
            } finally {
                index.unlock()
            }
        }
    }
}
