package com.mio.ui.git

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.data.workspace.FileView
import com.mio.motion.retainedSwitch
import com.mio.state.WorkbenchTab
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.GlassPrompt
import com.mio.ui.settings.SettingsReveal
import com.mio.ui.task.TaskAction
import com.mio.ui.workbench.WindowChip

/** 完整 Git 视图。宽窗左右并列，窄窗逐层进入；两种布局共用同一份状态。 */
@Composable
internal fun GitView(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val projectId by graph.threads.selectedProjectId.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val project = projects.find { it.id == projectId } ?: return
    val board = remember(project) { GitBoard.of(graph, project) }
    val workspace by graph.workspace.state.collectAsState()
    LaunchedEffect(board, workspace.treeVersion, workspace.git) { board.refresh() }

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 680.dp
        val split = board.split ?: wide
        BackHandler(enabled = board.depth > if (wide) 1 else 0) { board.back() }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.mio.ui.git.GitSection.entries.forEach { item ->
                        WindowChip(if (item == GitSection.CHANGES && board.groups.count > 0) "变更 ${board.groups.count}" else item.label, item == board.section) { board.section = item }
                    }
                }
                TaskAction(if (split) "行内对比" else "并排对比") { board.split = !split }
                DeskIconButton(Icons.Rounded.Refresh, "刷新", { graph.workspace.refresh(); board.refresh() }, enabled = !board.busy)
            }
            SettingsReveal(board.notice != null) {
                var text by remember { mutableStateOf("") }
                board.notice?.let { text = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text, Modifier.weight(1f), color = palette.approval, fontSize = DeskType.detail)
                    TaskAction("知道了", palette.textSecondary) { board.notice = null }
                }
            }
            if (board.missing) GitSetup(board)
            else if (board.loaded) {
                if (wide) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GitPage(board, GitTarget(board.section, 0), split, Modifier.weight(if (board.section == GitSection.BRANCHES) 1f else .42f))
                    if (board.section != GitSection.BRANCHES) GitPage(board, GitTarget(board.section, maxOf(1, board.depth)), split, Modifier.weight(.58f))
                } else GitPage(board, GitTarget(board.section, board.depth), split, Modifier.weight(1f))
            }
        }
    }
    board.pending?.let { GitConfirm(board, it) }
}

private data class GitTarget(val section: GitSection, val depth: Int)

/** 层级变化左右切换，分类变化上下切换；列表滚动位置由状态对象保留。 */
@Composable
private fun GitPage(board: GitBoard, target: GitTarget, split: Boolean, modifier: Modifier) {
    val order = target.section.ordinal * 10 + target.depth
    val previous = remember { mutableIntStateOf(order) }
    val direction = remember(target) { order.compareTo(previous.intValue) }
    SideEffect { previous.intValue = order }
    Column(modifier.fillMaxHeight().retainedSwitch(target, direction = direction)) {
        when {
            target.section == GitSection.BRANCHES -> GitBranches(board)
            target.section == GitSection.CHANGES && target.depth == 0 -> GitChanges(board)
            target.section == GitSection.HISTORY && target.depth == 0 -> GitCommits(board)
            target.section == GitSection.HISTORY && target.depth == 1 -> GitCommitDetail(board)
            else -> GitFile(board, split)
        }
    }
}

@Composable
private fun GitSetup(board: GitBoard) {
    val palette = LocalDeskPalette.current
    val engine by board.graph.engine.status.collectAsState()
    Text("此工作区还没有 Git 仓库。初始化只创建本地仓库，不会暂存、提交或上传文件。", color = palette.textSecondary, fontSize = DeskType.body)
    TaskAction(if (engine.ready) "初始化本地仓库" else "等待运行环境就绪", enabled = engine.ready && !board.busy) { board.initialize() }
}

@Composable
internal fun GitHint(text: String) = Text(text, Modifier.padding(8.dp), color = LocalDeskPalette.current.textMuted, fontSize = DeskType.detail)

@Composable
internal fun GitBack(board: GitBoard, title: String) {
    val palette = LocalDeskPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        DeskIconButton(Icons.Rounded.ArrowBack, "返回", { board.back() })
        Text(title, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.detail, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.StartEllipsis)
    }
}

/** 单个文件的差异：工作区文件可暂存，历史文件只读。 */
@Composable
private fun ColumnScope.GitFile(board: GitBoard, split: Boolean) {
    val palette = LocalDeskPalette.current
    val graph = board.graph
    val changes = board.section == GitSection.CHANGES
    val name = (if (changes) board.change?.name else board.file) ?: return GitHint(if (changes) "选择文件查看差异" else "选择提交查看详情")
    val view = board.view
    GitBack(board, name)
    if (view == null) return GitHint("正在读取…")
    val dirty = changes && name in board.drafts
    val conflict = changes && name in board.groups.conflicts
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Text(sizes(view), Modifier.padding(horizontal = 8.dp), color = palette.textMuted, fontSize = DeskType.caption)
        if (conflict) TaskAction("标记为已解决", enabled = !board.busy) { board.resolve(name) }
        else if (changes) TaskAction(if (view.path.staged) "取消暂存文件" else "暂存文件", enabled = !board.busy) {
            view.patch?.let { board.stage(it, null) } ?: board.move(listOf(name), view.path.staged)
        }
        if (changes && view.after != null) TaskAction("打开编辑", palette.textSecondary) {
            graph.fileBrowser.follow(false); graph.workspace.openFile(name); graph.shell.selectTab(WorkbenchTab.CODE)
        }
    }
    if (dirty) Text("此文件有未保存的编辑，差异中不包含", Modifier.padding(horizontal = 8.dp), color = palette.approval, fontSize = DeskType.caption)
    val patch = view.patch
    if (patch == null) return GitHint((if (conflict) "文件存在合并冲突。请编辑后标记为已解决。\n" else "") + view.reason.orEmpty())
    if (patch.blocks.isEmpty() && (changes || board.folder == null)) return GitHint("只有文件属性变化，或文件为空")
    key(view.path, board.commit?.id) {
        ReviewLines(patch, split, if (view.path.staged) "取消暂存" else "暂存", if (changes) { block -> board.stage(patch, block) } else null,
            if (!changes || view.path.staged || dirty || patch.before == null || patch.after == null) null else { block ->
                if (graph.threads.selectedProjectId.value == board.project.id) {
                    graph.fileBrowser.follow(false)
                    graph.workspace.previewRevert(name, patch.after.text, patch.applyBlock(block, true)!!.text)
                    graph.shell.selectTab(WorkbenchTab.CODE)
                }
            }, { block -> com.mio.ui.quote.quoteDiff(board.project.id, patch, block, if (changes) if (view.path.staged) "已暂存" else "未暂存" else "提交 ${board.commit?.short.orEmpty()}") })
    }
}

private fun sizes(view: FileView): String = when {
    view.before == null && view.after == null -> ""
    view.before == null -> "新文件 · ${com.mio.usb.size(view.after!!)}"
    view.after == null -> "已删除 · 原 ${com.mio.usb.size(view.before)}"
    view.before == view.after -> com.mio.usb.size(view.after)
    else -> "${com.mio.usb.size(view.before)} → ${com.mio.usb.size(view.after)}"
}

@Composable
private fun GitConfirm(board: GitBoard, pending: GitPending) {
    val palette = LocalDeskPalette.current
    val impact = pending.impact
    // 切换到内容相同的分支时没有受影响的文件，仍可执行。
    val allowed = impact.reason == null && impact.blocked.isEmpty()
    var confirmed by remember(pending) { mutableStateOf(false) }
    GlassPrompt({ board.pending = null; if (confirmed) pending.run() }, { Text(pending.title) }, {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (pending.note.isNotBlank()) Text(pending.note, color = palette.textSecondary, fontSize = DeskType.detail)
            impact.reason?.let { Text(it, color = palette.danger, fontSize = DeskType.detail) }
            if (impact.blocked.isNotEmpty()) Text("${impact.blocked.size} 个文件有未提交或未保存的修改，请先处理，避免被覆盖。", color = palette.danger, fontSize = DeskType.detail)
            if (impact.files.isNotEmpty()) Text("影响 ${impact.files.size} 个文件", color = palette.textMuted, fontSize = DeskType.caption)
            LazyColumn(Modifier.heightIn(max = 260.dp)) {
                items(impact.files.size) { index ->
                    val item = impact.files[index]
                    FileLine(item.name, item.code, if (item.name in impact.blocked) "有本地修改" else null)
                }
            }
        }
    }, { close -> TaskAction(pending.action, enabled = allowed) { confirmed = true; close() } }, { close -> TaskAction(if (allowed) "取消" else "关闭", palette.textSecondary, onClick = close) })
}
