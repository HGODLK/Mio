package com.mio.data.workspace

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.dircache.DirCacheCheckout
import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.ObjectInserter
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.RefUpdate
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.RepositoryState
import org.eclipse.jgit.lib.TreeFormatter
import org.eclipse.jgit.merge.MergeStrategy
import org.eclipse.jgit.merge.ResolveMerger
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevSort
import org.eclipse.jgit.revwalk.RevTree
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.treewalk.filter.TreeFilter

internal data class CommitPage(val commits: List<CommitNode>, val more: Boolean)
internal data class CommitFile(val name: String, val code: Char)
internal data class TreeItem(val path: String, val folder: Boolean, val size: Long)
internal data class BranchItem(val name: String, val ref: String, val tip: String, val current: Boolean, val remote: Boolean)

/** 操作前的影响预览；[blocked] 是因本地修改而不能动的文件。[token] 用于执行前复核。 */
internal data class GitImpact(val files: List<CommitFile>, val blocked: List<String>, val reason: String?, val token: String) {
    val allowed get() = reason == null && blocked.isEmpty() && files.isNotEmpty()
}

/** 历史、分支与回退。所有写操作都先核对本地修改，不强制覆盖，也不连接远端。 */
internal class GitHistory(private val root: File) {
    private val author get() = PersonIdent("DeskOne", "deskone@local")

    fun log(count: Int): CommitPage = open { repo ->
        RevWalk(repo).use { walk ->
            val labels = HashMap<String, MutableList<String>>()
            val head = repo.resolve(Constants.HEAD)
            if (head != null && repo.fullBranch?.startsWith(Constants.R_HEADS) != true) labels.getOrPut(head.name) { ArrayList() } += "HEAD"
            for (ref in repo.refDatabase.refs) {
                val id = (repo.refDatabase.peel(ref).peeledObjectId ?: ref.objectId) ?: continue
                val name = when {
                    ref.isSymbolic -> continue
                    ref.name.startsWith(Constants.R_HEADS) || ref.name.startsWith(Constants.R_REMOTES) || ref.name.startsWith(Constants.R_TAGS) -> Repository.shortenRefName(ref.name)
                    else -> continue
                }
                val commit = runCatching { walk.parseCommit(id) }.getOrNull() ?: continue
                labels.getOrPut(commit.name) { ArrayList() } += name
                walk.markStart(commit)
            }
            if (head != null) walk.markStart(walk.parseCommit(head))
            walk.sort(RevSort.TOPO)
            walk.sort(RevSort.COMMIT_TIME_DESC, true)
            val rows = walk.asSequence().take(count + 1).map { node(it, labels[it.name].orEmpty()) }.toList()
            CommitPage(rows.take(count), rows.size > count)
        }
    }

    private fun node(commit: RevCommit, labels: List<String>) = CommitNode(commit.name, commit.parents.map { it.name },
        commit.authorIdent.name, commit.authorIdent.emailAddress, commit.authorIdent.getWhen().time, commit.shortMessage, commit.fullMessage.trim(), labels)

    /** [base] 为空时与第一父提交比较；首个提交与空树比较。 */
    fun changed(id: String, base: String? = null): List<CommitFile> = open { repo ->
        RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(ObjectId.fromString(id))
            diff(repo, base(walk, commit, base), commit.tree)
        }
    }

    private fun base(walk: RevWalk, commit: RevCommit, base: String?): RevTree? =
        if (base != null) walk.parseCommit(ObjectId.fromString(base)).tree else commit.parents.firstOrNull()?.let { walk.parseCommit(it).tree }

    private fun diff(repo: Repository, before: ObjectId?, after: ObjectId): List<CommitFile> = TreeWalk(repo).use { tree ->
        if (before == null) tree.addTree(org.eclipse.jgit.treewalk.EmptyTreeIterator()) else tree.addTree(before)
        tree.addTree(after)
        tree.isRecursive = true
        tree.filter = TreeFilter.ANY_DIFF
        DiffEntry.scan(tree).map {
            CommitFile(if (it.changeType == DiffEntry.ChangeType.DELETE) it.oldPath else it.newPath, when (it.changeType) {
                DiffEntry.ChangeType.ADD -> 'A'; DiffEntry.ChangeType.DELETE -> 'D'; else -> 'M'
            })
        }.sortedBy { it.name }
    }

    fun tree(id: String, folder: String): List<TreeItem> = open { repo ->
        RevWalk(repo).use { walk ->
            val top = walk.parseCommit(ObjectId.fromString(id)).tree
            val at = if (folder.isEmpty()) top else TreeWalk.forPath(repo, folder, top)?.use { it.getObjectId(0) } ?: return@open emptyList()
            TreeWalk(repo).use { tree ->
                tree.addTree(at)
                buildList {
                    while (tree.next()) {
                        val dir = tree.getFileMode(0) == FileMode.TREE
                        val size = if (dir || tree.getFileMode(0) == FileMode.GITLINK) 0 else repo.newObjectReader().use { it.getObjectSize(tree.getObjectId(0), Constants.OBJ_BLOB) }
                        add(TreeItem(if (folder.isEmpty()) tree.nameString else "$folder/${tree.nameString}", dir, size))
                    }
                }.sortedWith(compareBy({ !it.folder }, { it.path }))
            }
        }
    }

    /** [whole] 为真时只看该版本的完整内容，不与父提交比较。 */
    fun view(id: String, name: String, base: String? = null, whole: Boolean = false): FileView = open { repo ->
        RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(ObjectId.fromString(id))
            val after = entry(repo, commit.tree, name)
            val before = if (whole) after else base(walk, commit, base)?.let { entry(repo, it, name) }
            FileView.of(ReviewPath(name, true), { before?.let { it.second } }, { after?.let { it.second } }) {
                ReviewPatch(ReviewPath(name, true), before?.let { readBlob(repo, it.first, it.third) }, after?.let { readBlob(repo, it.first, it.third) })
            }
        }
    }

    private fun entry(repo: Repository, tree: ObjectId, name: String): Triple<ObjectId, Long, FileMode>? =
        TreeWalk.forPath(repo, name, tree)?.use {
            val id = it.getObjectId(0)
            val mode = it.getFileMode(0)
            Triple(id, if (mode == FileMode.GITLINK || mode == FileMode.TREE) 0L else repo.open(id, Constants.OBJ_BLOB).size, mode)
        }

    fun branches(): List<BranchItem> = Git.open(root).use { git ->
        val repo = git.repository
        git.branchList().setListMode(ListBranchCommand.ListMode.ALL).call().filter { !it.isSymbolic }.map {
            BranchItem(Repository.shortenRefName(it.name), it.name, it.objectId.name, it.name == repo.fullBranch, it.name.startsWith(Constants.R_REMOTES))
        }.sortedWith(compareBy({ !it.current }, { it.remote }, { it.name }))
    }

    /** 新建分支不改动工作区。 */
    fun createBranch(name: String, from: String?) = Git.open(root).use { git ->
        require(Repository.isValidRefName(Constants.R_HEADS + name)) { "分支名称无效" }
        require(git.repository.findRef(Constants.R_HEADS + name) == null) { "已有同名分支" }
        require(from != null || git.repository.resolve(Constants.HEAD) != null) { "请先提交一次再新建分支" }
        git.branchCreate().setName(name).setStartPoint(from ?: Constants.HEAD).call()
        Unit
    }

    fun switchImpact(branch: String, drafts: Set<String>): GitImpact = open { repo ->
        RevWalk(repo).use { walk ->
            val head = repo.resolve(Constants.HEAD)?.let { walk.parseCommit(it) }
            val target = walk.parseCommit(repo.resolve(Constants.R_HEADS + branch) ?: error("分支不存在"))
            val files = diff(repo, head?.tree, target.tree)
            GitImpact(files, touched(repo, files, drafts), busy(repo), "${head?.name}:${target.name}")
        }
    }

    fun switchBranch(branch: String, expected: String, drafts: Set<String>) {
        val now = switchImpact(branch, drafts)
        check(now.token == expected) { "分支已变化，请重新核对" }
        check(now.reason == null) { now.reason.orEmpty() }
        check(now.blocked.isEmpty()) { "有未提交的修改会被影响，请先处理" }
        Git.open(root).use { git ->
            try { git.checkout().setName(branch).call() }
            catch (e: CheckoutConflictException) { throw IllegalStateException("本地修改与目标分支冲突：${e.conflictingPaths.take(3).joinToString("、")}", e) }
        }
    }

    private class Undo(val head: RevCommit, val tree: ObjectId?, val conflicts: List<String>)

    /** 在内存中求反向结果，不改动工作区。合并提交相对第一父提交。 */
    private fun undo(repo: Repository, walk: RevWalk, id: String): Undo {
        val head = walk.parseCommit(repo.resolve(Constants.HEAD) ?: error("还没有提交"))
        val commit = walk.parseCommit(ObjectId.fromString(id))
        check(walk.isMergedInto(commit, head)) { "只能反向当前分支里的提交" }
        val merger = MergeStrategy.RECURSIVE.newMerger(repo, true) as ResolveMerger
        val parent: ObjectId = commit.parents.firstOrNull()?.let { walk.parseCommit(it).tree }
            ?: repo.newObjectInserter().use { writer -> writer.insert(TreeFormatter()).also { writer.flush() } }
        merger.setBase(commit.tree)
        val done = merger.merge(head.tree, parent)
        return Undo(head, if (done) merger.resultTreeId else null, if (done) emptyList() else merger.unmergedPaths.sorted())
    }

    fun undoImpact(id: String, drafts: Set<String>): GitImpact = open { repo ->
        RevWalk(repo).use { walk ->
            walk.isRetainBody = true
            val plan = undo(repo, walk, id)
            if (plan.tree == null) return@open GitImpact(plan.conflicts.map { CommitFile(it, 'U') }, emptyList(), "后续提交改过相同内容，无法自动反向", "")
            val files = diff(repo, plan.head.tree, plan.tree)
            GitImpact(files, touched(repo, files, drafts), busy(repo) ?: "这个提交的改动已不存在".takeIf { files.isEmpty() }, "${plan.head.name}:${plan.tree.name}")
        }
    }

    /** 生成一个新的反向提交；原历史不变，无关的本地修改与暂存保持原样。 */
    fun undo(id: String, expected: String, drafts: Set<String>): String = open { repo ->
        RevWalk(repo).use { walk ->
            val now = undoImpact(id, drafts)
            check(now.allowed && now.token == expected) { "工作区或分支已变化，请重新核对" }
            val plan = undo(repo, walk, id)
            val target = checkNotNull(plan.tree)
            val subject = walk.parseCommit(ObjectId.fromString(id)).shortMessage
            val made = repo.newObjectInserter().use { writer ->
                writer.insert(CommitBuilder().apply {
                    setTreeId(target); setParentId(plan.head); author = this@GitHistory.author; committer = this@GitHistory.author
                    message = "撤销“$subject”\n\n撤销提交 $id"
                }).also { writer.flush() }
            }
            switchTree(repo, plan.head.tree, target)
            val moved = repo.updateRef(Constants.HEAD).apply {
                setNewObjectId(made); setExpectedOldObjectId(plan.head); setRefLogMessage("revert: $subject", false)
            }.update()
            if (moved != RefUpdate.Result.FAST_FORWARD) {
                switchTree(repo, target, plan.head.tree)
                error("分支已变化，未生成反向提交")
            }
            made.name.take(7)
        }
    }

    private fun switchTree(repo: Repository, from: ObjectId, to: ObjectId) =
        check(DirCacheCheckout(repo, from, repo.lockDirCache(), to).apply { setFailOnConflict(true) }.checkout()) { "部分文件未能更新，请检查工作区" }

    /** 还原只写工作副本，不暂存、不提交。 */
    fun restoreImpact(id: String, names: Set<String>, drafts: Set<String>): GitImpact = open { repo ->
        RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(ObjectId.fromString(id))
            val index = repo.readDirCache()
            val untracked = ArrayList<String>()
            var linked = false
            val files = names.sorted().mapNotNull { name ->
                val file = target(name)
                val wanted = TreeWalk.forPath(repo, name, commit.tree)?.use { it.getObjectId(0) to it.getFileMode(0) }
                if (wanted != null && wanted.second != FileMode.REGULAR_FILE && wanted.second != FileMode.EXECUTABLE_FILE || Files.isSymbolicLink(file.toPath())) { linked = true; return@mapNotNull null }
                if (file.exists() && index.getEntry(name) == null) untracked += name
                val now = if (file.isFile) hash(file) else null
                when {
                    now == wanted?.first -> null
                    now == null -> CommitFile(name, 'A')
                    wanted == null -> CommitFile(name, 'D')
                    else -> CommitFile(name, 'M')
                }
            }
            GitImpact(files, (touched(repo, files, drafts) + untracked).distinct().sorted(),
                if (linked) "暂不支持还原链接或子模块" else busy(repo) ?: "所选文件与该版本一致".takeIf { files.isEmpty() },
                files.joinToString("|") { it.name + ":" + target(it.name).let { file -> if (file.isFile) hash(file).name else "" } })
        }
    }

    fun restore(id: String, names: Set<String>, expected: String, drafts: Set<String>) = open { repo ->
        val now = restoreImpact(id, names, drafts)
        check(now.allowed && now.token == expected) { "工作区已变化，请重新核对" }
        RevWalk(repo).use { walk ->
            val tree = walk.parseCommit(ObjectId.fromString(id)).tree
            // 先把所有内容写到临时文件，全部成功后再逐个替换。
            val ready = ArrayList<Triple<File, File?, Boolean>>()
            try {
                for (item in now.files) {
                    val file = target(item.name)
                    val found = TreeWalk.forPath(repo, item.name, tree)?.use { it.getObjectId(0) to (it.getFileMode(0) == FileMode.EXECUTABLE_FILE) }
                    if (found == null) { ready += Triple(file, null, false); continue }
                    file.parentFile!!.mkdirs()
                    val temp = File.createTempFile(".mio-restore", null, file.parentFile)
                    ready += Triple(file, temp, found.second)
                    temp.outputStream().use { repo.open(found.first, Constants.OBJ_BLOB).copyTo(it) }
                }
                for ((file, temp, executable) in ready) {
                    if (temp == null) check(file.delete()) { "无法删除 ${file.name}" }
                    else {
                        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        file.setExecutable(executable)
                    }
                }
            } finally { ready.forEach { it.second?.delete() } }
        }
    }

    private fun target(name: String): File {
        require(name.isNotBlank() && name.split('/').none { it in setOf(".", "..", ".git", "") })
        val file = File(root.canonicalFile, name)
        // 只核对父目录，文件本身是否为链接由调用处判断。
        require(file.parentFile!!.canonicalFile == file.parentFile) { "路径经过符号链接" }
        return file
    }

    private fun hash(file: File): ObjectId = ObjectInserter.Formatter().use { writer -> file.inputStream().use { writer.idFor(Constants.OBJ_BLOB, file.length(), it) } }

    /** 与 [files] 重叠的本地修改、未跟踪文件和编辑器草稿。 */
    private fun touched(repo: Repository, files: List<CommitFile>, drafts: Set<String>): List<String> {
        val s = Git(repo).status().call()
        val dirty = s.modified + s.untracked + s.missing + s.added + s.changed + s.removed + s.conflicting + drafts
        return files.map { it.name }.filter { it in dirty }
    }

    private fun busy(repo: Repository): String? =
        if (repo.repositoryState in setOf(RepositoryState.SAFE, RepositoryState.BARE)) null else "仓库正在合并或变基，请先完成"

    private fun <T> open(block: (Repository) -> T): T = Git.open(root).use { block(it.repository) }
}
