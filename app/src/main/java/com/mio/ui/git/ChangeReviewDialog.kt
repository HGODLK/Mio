package com.mio.ui.git

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.data.workspace.ChangeBlock
import com.mio.data.workspace.ReviewPatch
import com.mio.data.workspace.ReviewPath
import com.mio.motion.deskTween
import com.mio.state.WorkbenchTab
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.DeskModalDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ChangeReviewDialog(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val project = remember { graph.threads.currentProject() }
    val review = remember { graph.workspace.reviewFor(project) }
    var files by remember { mutableStateOf(emptyList<ReviewPath>()) }
    var selected by remember { mutableStateOf<ReviewPath?>(null) }
    var patch by remember { mutableStateOf<ReviewPatch?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val engine by graph.engine.status.collectAsState()
    val workspace by graph.workspace.state.collectAsState()
    LaunchedEffect(revision, engine.ready) {
        notice = null
        busy = true
        patch = null
        missing = withContext(Dispatchers.IO) { !review.initialized }
        if (missing) {
            files = emptyList()
            selected = null
            busy = false
            return@LaunchedEffect
        }
        runCatching { withContext(Dispatchers.IO) { review.paths() } }
            .onSuccess { paths ->
                files = paths
                selected = paths.find { it == selected } ?: paths.find { it.name == selected?.name } ?: paths.firstOrNull()
                notice = if (paths.isEmpty()) "没有可审查的更改" else null
            }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it
                    notice = "无法读取 Git 工作区" }
        busy = false
    }
    LaunchedEffect(selected, files, revision, busy) {
        val path = selected ?: return@LaunchedEffect
        if (busy) return@LaunchedEffect
        patch = null
        runCatching { withContext(Dispatchers.IO) { review.load(path) } }
            .onSuccess { patch = it }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it
                    notice = it.message ?: "文件读取失败" }
    }
    fun stage(snapshot: ReviewPatch, block: ChangeBlock?) {
        if (busy || project.id != workspace.projectId) return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { review.updateIndex(snapshot, block) } }
                .onSuccess { graph.workspace.refresh(); revision++ }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it
                    notice = it.message ?: "更新暂存区失败" }
            busy = false
        }
    }
    DeskModalDialog({ graph.shell.setReview(false) }, Modifier.widthIn(max = 1200.dp).fillMaxWidth(0.96f).fillMaxHeight(0.9f)) { close ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("审查 · ${project.name}", Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Action(if (split) "行内对比" else "左右对比") { split = !split }
            DeskIconButton(Icons.Rounded.Refresh, "刷新", { revision++ }, enabled = !busy)
            DeskIconButton(Icons.Rounded.Close, "关闭", close)
        }
        if (missing && !busy && !engine.ready) {
            Text("等待运行环境就绪后可初始化 Git 仓库", color = palette.textSecondary, fontSize = DeskType.body)
        } else if (missing && !busy) {
            Text("此工作区尚未建立 Git 仓库。初始化只创建本地仓库，不会暂存、提交或上传文件。",
                color = palette.textSecondary, fontSize = DeskType.body)
            Action("初始化本地 Git 仓库") {
                if (!busy && project.id == workspace.projectId) {
                    busy = true
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { review.initialize() } }
                            .onSuccess { graph.workspace.refresh(); revision++ }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it
                    notice = it.message ?: "无法初始化 Git 仓库" }
                        busy = false
                    }
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(files, key = { it.toString() }) { file ->
                val tint by animateColorAsState(if (file == selected) palette.accentSoft else palette.low, deskTween(160), label = "审查文件")
                Text((if (file.staged) "已暂存  " else "工作区  ") + file.name, Modifier.clip(RoundedCornerShape(9.dp))
                    .background(tint).clickable(enabled = !busy) { notice = null; selected = file }.padding(10.dp),
                    color = if (file == selected) palette.textPrimary else palette.textSecondary, fontSize = DeskType.detail)
            }
        }
        notice?.let { Text(it, color = palette.approval, fontSize = DeskType.detail) }
        val current = patch
        if (busy) Text("处理中…", color = palette.textMuted)
        else if (current != null && current.path == selected) {
            val path = current.path
            val verb = if (path.staged) "取消暂存" else "暂存"
            val dirty = path.name in workspace.dirtyPaths
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (path.staged) "HEAD → 暂存区" else "暂存区 → 磁盘", Modifier.weight(1f),
                    color = palette.textSecondary, fontSize = DeskType.detail)
                Action(verb + "文件") { stage(current, null) }
            }
            if (dirty) Text("此文件有编辑草稿，当前对比不含未保存内容", color = palette.approval, fontSize = DeskType.caption)
            if (current.blocks.isEmpty()) Text("仅文件属性或空文件变更", color = palette.textMuted)
            key(path, revision) {
                ReviewLines(current, split, verb, { stage(current, it) },
                    if (path.staged || dirty || current.before == null || current.after == null) null
                    else { block ->
                        if (graph.threads.selectedProjectId.value == project.id) {
                            graph.fileBrowser.follow(false)
                            graph.workspace.previewRevert(path.name, current.after.text, current.applyBlock(block, true)!!.text)
                            graph.shell.selectTab(WorkbenchTab.CODE)
                            close()
                        }
                    })
            }
        }
    }
}

@Composable
private fun Action(label: String, click: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(label, Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = click).padding(horizontal = 9.dp, vertical = 7.dp),
        color = palette.accent, fontSize = DeskType.detail)
}

@Composable
private fun ColumnScope.ReviewLines(
    patch: ReviewPatch, split: Boolean, verb: String,
    stage: (ChangeBlock) -> Unit, revert: ((ChangeBlock) -> Unit)?,
) {
    val palette = LocalDeskPalette.current
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        patch.blocks.forEachIndexed { index, block ->
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(palette.low, RoundedCornerShape(9.dp)),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("  −${block.a + 1}  +${block.b + 1}", Modifier.weight(1f), color = palette.textMuted,
                        fontFamily = MonoFamily, fontSize = DeskType.caption)
                    if (revert != null) Action("撤销到草稿") { revert(block) }
                    Action(verb + "块") { stage(block) }
                }
            }
            val preceding = minOf(2, block.a - (patch.blocks.getOrNull(index - 1)?.endA ?: 0))
            items(preceding) { i -> CodeLine(patch.left[block.a - preceding + i], 0, Modifier.fillMaxWidth()) }
            val removed = block.endA - block.a
            val added = block.endB - block.b
            if (split) {
                items(maxOf(removed, added)) { i ->
                    Row(Modifier.fillMaxWidth()) {
                        CodeLine(if (i < removed) patch.left[block.a + i] else null, -1, Modifier.weight(1f))
                        CodeLine(if (i < added) patch.right[block.b + i] else null, 1, Modifier.weight(1f))
                    }
                }
            } else {
                items(removed) { CodeLine(patch.left[block.a + it], -1, Modifier.fillMaxWidth()) }
                items(added) { CodeLine(patch.right[block.b + it], 1, Modifier.fillMaxWidth()) }
            }
            if (index == patch.blocks.lastIndex) {
                items(minOf(2, patch.left.size - block.endA)) { CodeLine(patch.left[block.endA + it], 0, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun CodeLine(line: String?, kind: Int, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val bg = when { line == null || kind == 0 -> palette.base; kind > 0 -> palette.diffAddBg; else -> palette.diffDelBg }
    Box(modifier.background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        if (line != null) SelectionContainer {
            val prefix = when (kind) { 1 -> "+ "; -1 -> "− "; else -> "  " }
            Text(prefix + line.trimEnd('\r', '\n') + if (line.endsWith('\n')) "" else "  ↵ 无末尾换行",
                color = palette.textPrimary, fontSize = DeskType.caption, fontFamily = MonoFamily)
        }
    }
}
