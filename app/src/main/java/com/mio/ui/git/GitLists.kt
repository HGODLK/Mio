package com.mio.ui.git

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.data.workspace.*
import com.mio.motion.deskTween
import com.mio.theme.DeskPalette
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.chat.copyToClipboard
import com.mio.ui.settings.SettingsField
import com.mio.ui.settings.SettingsReveal
import com.mio.ui.task.TaskAction
import com.mio.ui.workbench.WindowChip
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
private fun time(value: Long) = stamp.format(Instant.ofEpochMilli(value))

@Composable
internal fun FileLine(name: String, code: Char, note: String? = null, selected: Boolean = false, action: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val palette = LocalDeskPalette.current
    val tint by animateColorAsState(if (selected) palette.accentSoft else Color.Transparent, deskTween(160), label = "Git 文件")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(tint).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 36.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(code.toString(), Modifier.width(18.dp), color = when (code) { 'A' -> palette.cdp; 'D' -> palette.danger; 'U' -> palette.approval; else -> palette.claudeAccent },
            fontFamily = MonoFamily, fontSize = DeskType.caption, fontWeight = FontWeight.Bold)
        Text(name, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        note?.let { Text(it, Modifier.padding(horizontal = 6.dp), color = palette.approval, fontSize = DeskType.caption) }
        action?.invoke()
    }
}

@Composable
internal fun ColumnScope.GitChanges(board: GitBoard) {
    val palette = LocalDeskPalette.current
    val groups = board.groups
    val dirty = board.graph.workspace.state.collectAsState().value.dirtyPaths
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), board.lists.getValue(GitSection.CHANGES)) {
        if (groups.count == 0) item { GitHint("工作区没有未提交的更改") }
        fun group(title: String, names: List<String>, staged: Boolean, code: Char, all: String?) {
            if (names.isEmpty()) return
            item(title) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$title ${names.size}", Modifier.weight(1f).padding(start = 8.dp), color = palette.textMuted, fontSize = DeskType.caption)
                    if (all != null) TaskAction(all, enabled = !board.busy) { board.move(names, staged) }
                }
            }
            items(names, key = { "$title/$it" }) { name ->
                val path = ReviewPath(name, staged)
                FileLine(name, code, if (name in dirty) "未保存" else null, board.change == path, if (all == null) null else ({
                    TaskAction(if (staged) "取消" else "暂存", enabled = !board.busy) { board.move(listOf(name), staged) }
                })) { board.openChange(path) }
            }
        }
        group("冲突", groups.conflicts, false, 'U', null)
        group("已暂存", groups.staged, true, 'M', "全部取消")
        group("未暂存", groups.unstaged, false, 'M', "全部暂存")
        group("未跟踪", groups.untracked, false, 'A', "全部暂存")
    }
    SettingsReveal(groups.count > 0) {
        Column {
            SettingsField("提交说明", board.message, { board.message = it }, Modifier.fillMaxWidth(), placeholder = "这次改了什么", singleLine = false)
            Row {
                val ready = board.message.isNotBlank() && !board.busy && groups.conflicts.isEmpty()
                TaskAction("提交暂存（${groups.staged.size}）", enabled = ready && groups.staged.isNotEmpty()) { board.previewCommit(false) }
                TaskAction("提交全部（${groups.count}）", enabled = ready) { board.previewCommit(true) }
            }
        }
    }
}

private fun DeskPalette.lane(index: Int) = listOf(accent, claudeAccent, cdp, approval, agyAccent, dshAccent).let { it[index % it.size] }

/** 每行只画自己这一段，相邻行首尾相接；过多的分支并到最后一条。 */
private fun Modifier.commitGraph(row: GraphRow, palette: DeskPalette) = drawBehind {
    val step = 12.dp.toPx()
    val middle = size.height / 2
    fun x(lane: Int) = 12.dp.toPx() + minOf(lane, MAX_LANE) * step
    val stroke = Stroke(1.6.dp.toPx())
    fun link(from: Int, startY: Float, to: Int, endY: Float, color: Int) {
        val path = Path().apply {
            moveTo(x(from), startY)
            val half = (startY + endY) / 2
            cubicTo(x(from), half, x(to), half, x(to), endY)
        }
        drawPath(path, palette.lane(color), style = stroke)
    }
    row.through.forEach { link(it, 0f, it, size.height, it) }
    row.top.forEach { link(it, 0f, row.lane, middle, it) }
    row.bottom.forEach { link(row.lane, middle, it, size.height, it) }
    drawCircle(palette.lane(row.lane), 4.dp.toPx(), Offset(x(row.lane), middle))
}
private const val MAX_LANE = 7

@Composable
internal fun ColumnScope.GitCommits(board: GitBoard) {
    val palette = LocalDeskPalette.current
    SettingsReveal(board.compare != null) {
        var from by remember { mutableStateOf("") }
        board.compare?.let { from = it.short }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("比较起点 $from，再选一个提交", Modifier.weight(1f).padding(start = 8.dp), color = palette.textSecondary, fontSize = DeskType.detail)
            TaskAction("取消", palette.textSecondary) { board.compare = null }
        }
    }
    val commits = board.page.commits
    val width = 24.dp + 12.dp * minOf(MAX_LANE, board.rows.maxOfOrNull { row -> maxOf(row.lane, row.bottom.maxOrNull() ?: 0, row.through.maxOrNull() ?: 0) } ?: 0)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), board.lists.getValue(GitSection.HISTORY)) {
        if (commits.isEmpty()) item { GitHint("还没有提交") }
        items(commits.size, key = { commits[it].id }) { index ->
            val node = commits[index]
            val tint by animateColorAsState(if (board.commit?.id == node.id) palette.accentSoft else Color.Transparent, deskTween(160), label = "提交")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(tint).clickable { board.openCommit(node) }
                .commitGraph(board.rows[index], palette).heightIn(min = 50.dp).padding(start = width, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    node.labels.take(3).forEach { GitLabel(it) }
                    Text(node.subject.ifBlank { "（无说明）" }, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("${node.short} · ${node.author} · ${time(node.time)}", color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (board.page.more) item("more") {
            // 滚到末尾才读取下一页。
            LaunchedEffect(commits.size) { board.more() }
            GitHint("正在加载更早的提交…")
        }
    }
}

@Composable
private fun GitLabel(text: String) {
    val palette = LocalDeskPalette.current
    Text(text, Modifier.widthIn(max = 110.dp).background(palette.accentSoft, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        color = palette.accent, fontSize = DeskType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.GitCommitDetail(board: GitBoard) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val node = board.commit ?: return GitHint("选择提交查看详情")
    val base = board.base
    val picked = board.picked
    var branching by remember(node.id) { mutableStateOf(false) }
    GitBack(board, if (base == null) node.short else "${base.short} → ${node.short}")
    fun toggle(name: String) { board.picked = picked.orEmpty().let { if (name in it) it - name else it + name } }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), board.commitList) {
        item("info") {
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(node.message.ifBlank { "（无说明）" }, color = palette.textPrimary, fontSize = DeskType.body)
                Text("${node.author} <${node.email}> · ${time(node.time)}", color = palette.textMuted, fontSize = DeskType.caption)
                if (node.labels.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) { node.labels.forEach { GitLabel(it) } }
                FlowRow(Modifier.offset(x = (-10).dp)) {
                    TaskAction("复制提交号", palette.textSecondary) { copyToClipboard(context, node.id) }
                    node.parents.forEach { parent -> TaskAction("父提交 ${parent.take(7)}", palette.textSecondary) { board.openParent(parent) } }
                    TaskAction("设为比较起点") { board.compare = node; board.back() }
                    TaskAction("新建分支") { branching = !branching }
                    if (base == null) TaskAction("生成反向提交", palette.danger, enabled = !board.busy) { board.previewUndo(node) }
                }
                SettingsReveal(branching) { NewBranch(board, node.id) { branching = false } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    WindowChip("改动 ${board.files.size}", board.folder == null) { board.browse(null) }
                    WindowChip("全部文件", board.folder != null) { if (board.folder == null) board.browse("") }
                    TaskAction(if (picked == null) "选择文件" else "取消选择", palette.textSecondary) { board.picked = if (picked == null) emptySet() else null }
                }
            }
        }
        if (board.folder == null) items(board.files, key = { "f/" + it.name }) { item ->
            FileLine(item.name, item.code, null, picked?.contains(item.name) == true) { if (picked != null) toggle(item.name) else board.openFile(item.name) }
        } else treeRows(board) { if (picked != null) toggle(it) else board.openFile(it) }
    }
    SettingsReveal(picked != null) {
        TaskAction("还原选定文件（${picked?.size ?: 0}）", enabled = !picked.isNullOrEmpty() && !board.busy) { board.previewRestore(node, picked.orEmpty()) }
    }
}

private fun LazyListScope.treeRows(board: GitBoard, open: (String) -> Unit) {
    val folder = board.folder.orEmpty()
    if (folder.isNotEmpty()) item("up") {
        FileLine("返回上级 · $folder", '‹') { board.browse(folder.substringBeforeLast('/', "")) }
    }
    items(board.tree, key = { "t/" + it.path }) { item ->
        val palette = LocalDeskPalette.current
        FileLine(item.path.substringAfterLast('/') + if (item.folder) "/" else "", if (item.folder) '▸' else '·', null, board.picked?.contains(item.path) == true,
            if (item.folder) null else ({ Text(com.mio.usb.size(item.size), Modifier.padding(end = 8.dp), color = palette.textMuted, fontSize = DeskType.caption) })) {
            if (item.folder) board.browse(item.path) else open(item.path)
        }
    }
}

@Composable
private fun NewBranch(board: GitBoard, from: String?, done: () -> Unit) {
    var name by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsField("分支名称", name, { name = it.trim() }, Modifier.weight(1f), placeholder = "feature/name", mono = true)
        TaskAction("新建", enabled = name.isNotEmpty() && !board.busy) { board.createBranch(name, from); name = ""; done() }
    }
}

@Composable
internal fun ColumnScope.GitBranches(board: GitBoard) {
    val palette = LocalDeskPalette.current
    var creating by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), board.lists.getValue(GitSection.BRANCHES)) {
        item("new") { NewBranch(board, null) {} }
        if (board.branches.isEmpty()) item { GitHint("提交一次后就可以使用分支") }
        items(board.branches, key = { it.ref }) { branch ->
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(branch.name, color = if (branch.current) palette.accent else palette.textPrimary, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(branch.tip.take(7) + (if (branch.current) " · 当前分支" else "") + if (branch.remote) " · 远端记录" else "", color = palette.textMuted, fontSize = DeskType.caption)
                    }
                    if (branch.remote) TaskAction("据此新建") { creating = if (creating == branch.ref) null else branch.ref }
                    else if (!branch.current) TaskAction("切换", enabled = !board.busy) { board.previewSwitch(branch.name) }
                }
                SettingsReveal(creating == branch.ref) { NewBranch(board, branch.tip) { creating = null } }
            }
        }
    }
}
