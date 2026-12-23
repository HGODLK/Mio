package com.mio.ui.git

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mio.AppGraph
import com.mio.core.model.Project
import com.mio.data.workspace.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class GitSection(val label: String) { CHANGES("变更"), HISTORY("历史"), BRANCHES("分支") }

/** 等待确认的操作及其影响范围。 */
internal class GitPending(val title: String, val note: String, val impact: GitImpact, val action: String, val run: () -> Unit)

/** 一个项目的 Git 视图状态；读写都在后台，操作完成前不接受第二次。 */
internal class GitBoard private constructor(val graph: AppGraph, val project: Project) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val root = graph.workspace.folder(project)
    private val review = ChangeReview(root)
    private val history = GitHistory(root)
    val lists = GitSection.entries.associateWith { LazyListState() }
    var commitList by mutableStateOf(LazyListState()); private set

    var section by mutableStateOf(GitSection.CHANGES)
    var loaded by mutableStateOf(false); private set
    var missing by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var notice by mutableStateOf<String?>(null)
    var pending by mutableStateOf<GitPending?>(null)
    var message by mutableStateOf("")
    var split by mutableStateOf<Boolean?>(null)

    var groups by mutableStateOf(GitGroups()); private set
    var page by mutableStateOf(CommitPage(emptyList(), false)); private set
    var rows by mutableStateOf<List<GraphRow>>(emptyList()); private set
    var branches by mutableStateOf<List<BranchItem>>(emptyList()); private set
    private var count = PAGE

    var change by mutableStateOf<ReviewPath?>(null); private set
    var commit by mutableStateOf<CommitNode?>(null); private set
    var base by mutableStateOf<CommitNode?>(null); private set
    /** 已选的比较起点；下一次点提交时与它比较。 */
    var compare by mutableStateOf<CommitNode?>(null)
    var files by mutableStateOf<List<CommitFile>>(emptyList()); private set
    /** 非空时浏览该版本的完整目录。 */
    var folder by mutableStateOf<String?>(null); private set
    var tree by mutableStateOf<List<TreeItem>>(emptyList()); private set
    var file by mutableStateOf<String?>(null); private set
    var picked by mutableStateOf<Set<String>?>(null)
    var view by mutableStateOf<FileView?>(null); private set

    private var refreshing: Job? = null
    private var detail: Job? = null
    private var opening: Job? = null

    val depth: Int get() = when (section) {
        GitSection.CHANGES -> if (change != null) 1 else 0
        GitSection.HISTORY -> if (commit == null) 0 else if (file == null) 1 else 2
        GitSection.BRANCHES -> 0
    }
    val drafts: Set<String> get() = graph.workspace.unsavedDrafts().filter { it.project == project.id }.map { it.path }.toSet()

    private class Snapshot(val groups: GitGroups, val page: CommitPage, val branches: List<BranchItem>)

    fun refresh() {
        refreshing?.cancel()
        refreshing = scope.launch {
            val limit = count
            val result = io { if (!review.initialized) null else Snapshot(review.groups(), history.log(limit), history.branches()) }
            result.onSuccess { data ->
                missing = data == null
                groups = data?.groups ?: GitGroups()
                page = data?.page ?: CommitPage(emptyList(), false)
                rows = layoutGraph(page.commits)
                branches = data?.branches.orEmpty()
                change?.let { now ->
                    // 暂存后同一文件会换组；优先留在原组，再看另一组，都没有就返回列表。
                    val next = listOf(now, now.copy(staged = !now.staged)).firstOrNull { it.name in if (it.staged) groups.staged else groups.unstaged + groups.untracked + groups.conflicts }
                    if (next == null) { change = null; view = null } else openChange(next)
                }
            }.onFailure { notice = it.message ?: "无法读取 Git 仓库" }
            loaded = true
        }
    }

    fun more() { if (page.more && count == page.commits.size) { count += PAGE; refresh() } }

    fun openChange(path: ReviewPath) {
        change = path
        load(path) { review.view(path) }
    }

    fun openCommit(node: CommitNode) {
        base = compare?.takeIf { it.id != node.id }
        compare = null; commit = node; file = null; folder = null; picked = null; view = null; files = emptyList()
        commitList = LazyListState()
        detail?.cancel()
        detail = scope.launch {
            io { history.changed(node.id, base?.id) }.onSuccess { files = it }.onFailure { notice = it.message ?: "无法读取提交" }
        }
    }

    fun openParent(id: String) {
        page.commits.find { it.id == id }?.let(::openCommit) ?: run { notice = "这个提交还没有加载，请在历史中继续向下加载" }
    }

    fun browse(path: String?) {
        folder = path
        if (path == null) return
        val id = commit?.id ?: return
        detail?.cancel()
        detail = scope.launch { io { history.tree(id, path) }.onSuccess { tree = it }.onFailure { notice = it.message ?: "无法读取目录" } }
    }

    fun openFile(name: String) {
        val id = commit?.id ?: return
        file = name
        val whole = folder != null
        val from = base?.id
        load(ReviewPath(name, true)) { history.view(id, name, from, whole) }
    }

    private fun load(path: ReviewPath, read: () -> FileView) {
        if (view?.path != path) view = null
        opening?.cancel()
        opening = scope.launch { io { read() }.onSuccess { view = it }.onFailure { notice = it.message ?: "无法读取文件" } }
    }

    fun back() {
        when {
            section == GitSection.CHANGES -> { change = null; view = null }
            file != null -> { file = null; view = null }
            else -> { commit = null; base = null; picked = null }
        }
    }

    fun initialize() = act("已初始化本地仓库") { review.initialize() }
    fun stage(patch: ReviewPatch, block: ChangeBlock?) = act(null) { review.updateIndex(patch, block) }
    fun move(names: List<String>, staged: Boolean) = act(null) { names.forEach { review.moveFile(ReviewPath(it, staged)) } }
    fun resolve(name: String) = act("已标记为解决") { review.resolve(name) }
    fun createBranch(name: String, from: String?) = act("已新建分支 $name") { history.createBranch(name, from) }

    fun previewCommit(all: Boolean) {
        val text = message.trim()
        plan({
            val now = review.groups()
            val names = if (all) (now.staged + now.unstaged + now.untracked).distinct().sorted() else now.staged
            GitImpact(names.map { CommitFile(it, if (it in now.untracked) 'A' else 'M') }, emptyList(),
                if (now.conflicts.isNotEmpty()) "还有未解决的冲突" else if (names.isEmpty()) "没有可提交的更改" else null, now.toString())
        }) { impact ->
            val unsaved = drafts.size
            GitPending(if (all) "提交全部更改" else "提交已暂存的更改", text + if (unsaved > 0) "\n\n$unsaved 个文件有未保存的编辑，不会包含在内。" else "", impact, "提交") {
                act("已提交", { message = "" }) {
                    check(review.groups().toString() == impact.token) { "工作区已变化，请重新核对" }
                    GitWorkspaceService(root).commitAll(text, stagedOnly = !all)
                }
            }
        }
    }

    fun previewSwitch(branch: String) {
        val open = drafts
        plan({
            // 两个分支内容一致时也允许切换。
            history.switchImpact(branch, open)
        }) { impact ->
            GitPending("切换到 $branch", if (impact.files.isEmpty()) "两个分支的文件一致。" else "以下文件会变为目标分支的版本，其余本地修改保留。", impact, "切换") {
                act("已切换到 $branch") { history.switchBranch(branch, impact.token, drafts) }
            }
        }
    }

    fun previewUndo(node: CommitNode) {
        val open = drafts
        plan({ history.undoImpact(node.id, open) }) { impact ->
            GitPending("生成反向提交", "撤销“${node.subject}”的改动，生成一个新提交，原有历史不变。" + if (node.parents.size > 1) "这是合并提交，将相对第一父提交撤销。" else "", impact, "生成") {
                act("已生成反向提交") { history.undo(node.id, impact.token, drafts) }
            }
        }
    }

    fun previewRestore(node: CommitNode, names: Set<String>) {
        val open = drafts
        plan({ history.restoreImpact(node.id, names, open) }) { impact ->
            GitPending("还原到 ${node.short}", "只改写工作区中的这些文件，不会暂存或提交。", impact, "还原") {
                act("已还原 ${impact.files.size} 个文件", { picked = null }) { history.restore(node.id, names, impact.token, drafts) }
            }
        }
    }

    private fun plan(read: () -> GitImpact, make: (GitImpact) -> GitPending) {
        if (busy) return
        busy = true
        scope.launch {
            try { io(read).onSuccess { pending = make(it) }.onFailure { notice = it.message ?: "无法核对影响范围" } } finally { busy = false }
        }
    }

    private fun act(done: String?, after: () -> Unit = {}, block: () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                io(block).onSuccess { after(); done?.let(graph.shell::showToast) }.onFailure { notice = it.message ?: "操作失败" }
            } finally { busy = false }
            if (graph.threads.selectedProjectId.value == project.id) graph.workspace.refresh()
            refresh()
        }
    }

    private suspend fun <T> io(block: () -> T): Result<T> =
        withContext(Dispatchers.IO) { runCatching(block) }.onFailure { if (it is CancellationException) throw it }

    companion object {
        private const val PAGE = 60
        private var last: GitBoard? = null

        /** 收起再打开时沿用同一份状态与滚动位置。 */
        fun of(graph: AppGraph, project: Project): GitBoard =
            last?.takeIf { it.graph === graph && it.project == project } ?: GitBoard(graph, project).also { last = it }
    }
}
