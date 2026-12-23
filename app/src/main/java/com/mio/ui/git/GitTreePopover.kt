package com.mio.ui.git

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.core.model.DiffLineType
import com.mio.core.model.GitFileChange
import com.mio.motion.deskTween
import com.mio.state.WorkbenchTab
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily

@Composable
fun GitTreePopover(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val workspace by graph.workspace.state.collectAsState()
    val git = workspace.git
    var message by remember { mutableStateOf("Mio 工作区更新") }

    LaunchedEffect(Unit) { graph.workspace.refresh() }

    Column(
        modifier = Modifier
            .width(340.dp)
            .heightIn(max = 460.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, palette.strong, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("更改", color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold)
                Text(if (git.isRepository) "本地 Git 仓库" else "未初始化 Git", color = palette.textMuted, fontSize = DeskType.caption)
            }
            Text("审查", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                onDismiss()
                graph.shell.setReview(true)
            }.padding(horizontal = 8.dp, vertical = 4.dp))
            Text("完整视图", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                onDismiss()
                graph.shell.selectTab(WorkbenchTab.GIT)
            }.padding(horizontal = 8.dp, vertical = 4.dp))
            Text("刷新", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                graph.workspace.refresh(true)
            }.padding(horizontal = 8.dp, vertical = 4.dp))
        }

        if (!git.isRepository) {
            Text("打开审查面板可初始化本地仓库", color = palette.textSecondary, fontSize = DeskType.detail)
            return@Column
        }
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(palette.low).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("⎇ ${git.branch} · ${git.headShort.ifBlank { "未提交" }}", color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(if (git.isClean) "无变更" else "${git.files.size} 个变更", color = palette.textMuted, fontSize = DeskType.caption)
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.width(26.dp).height(78.dp)) {
                val x = size.width / 2f
                drawLine(palette.strong, Offset(x, 13.dp.toPx()), Offset(x, 62.dp.toPx()), strokeWidth = 2.dp.toPx())
                drawCircle(palette.accent, radius = 5.dp.toPx(), center = Offset(x, 13.dp.toPx()))
                drawCircle(palette.container, radius = 5.dp.toPx(), center = Offset(x, 62.dp.toPx()))
                drawCircle(if (git.isClean) palette.cdp else palette.claudeAccent, radius = 5.dp.toPx(), center = Offset(x, 62.dp.toPx()), style = if (git.isClean) Stroke(2.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill)
            }
            Column(Modifier.weight(1f)) {
                Text("HEAD ${git.headShort}", color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Text(git.headSubject.ifBlank { "尚无提交记录" }, color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(13.dp))
                Text("工作区", color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Text(
                    if (git.isClean) "工作区干净，没有未提交更改" else "${git.files.size} 个文件存在未提交更改",
                    color = if (git.isClean) palette.cdp else palette.claudeAccent,
                    fontSize = DeskType.caption,
                )
            }
        }

        if (!git.isClean) {
            val listState = rememberLazyListState()
            val selectedPath = workspace.selectedPath
            // 刷新或从编辑器切换文件后，把当前文件对应的更改行滚回可见范围。
            LaunchedEffect(git.files, selectedPath) {
                val index = git.files.indexOfFirst { it.path == selectedPath }
                if (index >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                    listState.animateScrollToItem(index)
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 210.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(git.files, key = { it.path }, contentType = { "git-change" }) { change ->
                    GitChangeRow(
                        change = change,
                        selected = change.path == selectedPath,
                        onLocate = {
                            graph.shell.selectTab(WorkbenchTab.CODE)
                            if (change.status == 'D') graph.shell.showToast("${change.path} 已删除，无法在编辑器中打开")
                            else { graph.fileBrowser.follow(false); graph.workspace.openFile(change.path) }
                            onDismiss()
                        },
                        // 刷新后新增/移除的更改行淡入一次并让位，不重播未变化的行。
                        modifier = Modifier.animateItem(fadeInSpec = deskTween(160), placementSpec = deskTween(210), fadeOutSpec = null),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.low)
                        .padding(horizontal = 9.dp, vertical = 8.dp),
                ) {
                    BasicTextField(
                        value = message,
                        onValueChange = { message = it },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.caption),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text("提交暂存", color = palette.accent, fontSize = DeskType.caption,
                    modifier = Modifier.clickable(enabled = message.isNotBlank()) {
                        graph.workspace.commitAll(message, stagedOnly = true)
                    }.padding(vertical = 6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accent)
                        .clickable(enabled = message.isNotBlank()) { graph.workspace.commitAll(message) }
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                ) {
                    Text("提交全部", color = palette.onAccent, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        workspace.statusMessage?.let { status ->
            Text(status, color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 2)
        }
    }
}

/** 单条 Git 更改：状态、增删计数、按比例的比例条，以及选中时展开的紧凑差异块。 */
@Composable
private fun GitChangeRow(change: GitFileChange, selected: Boolean, onLocate: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val background by animateColorAsState(if (selected) palette.accentSoft else androidx.compose.ui.graphics.Color.Transparent, deskTween(140), label = "Git 文件选中")
    val marker = animateFloatAsState(if (selected) 1f else 0f, deskTween(140), label = "Git 文件定位标记")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .drawBehind {
                if (marker.value > 0f) drawLine(palette.accent.copy(alpha = marker.value), Offset.Zero, Offset(0f, size.height), 3.dp.toPx())
            }
            .clickable(onClick = onLocate)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val codeColor = when (change.status) { 'A' -> palette.cdp; 'D' -> palette.danger; 'M' -> palette.claudeAccent; else -> palette.approval }
            Text(change.status.toString(), color = codeColor, fontFamily = MonoFamily, fontSize = DeskType.caption, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(change.path, color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("+${change.added}", color = palette.cdp, fontSize = DeskType.caption, fontFamily = MonoFamily)
            Spacer(Modifier.width(5.dp))
            if (change.deleted > 0) Text("-${change.deleted}", color = palette.danger, fontSize = DeskType.caption, fontFamily = MonoFamily)
        }
        val added = change.added.coerceAtLeast(0)
        val deleted = change.deleted.coerceAtLeast(0)
        val total = added + deleted
        if (total > 0) {
            Row(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(palette.strong.copy(alpha = 0.35f))) {
                if (added > 0) Box(Modifier.weight(added.toFloat()).fillMaxHeight().background(palette.cdp))
                if (deleted > 0) Box(Modifier.weight(deleted.toFloat()).fillMaxHeight().background(palette.danger))
            }
        }
        AnimatedVisibility(visible = selected, enter = fadeIn(deskTween(150)), exit = fadeOut(deskTween(110))) {
            GitDiffChunk(change)
        }
    }
}

/** 紧凑差异块：最多列出几行增删片段，完整差异仍在代码编辑器里查看。 */
@Composable
private fun GitDiffChunk(change: GitFileChange) {
    val palette = LocalDeskPalette.current
    if (change.diff.isBinary) {
        Text("二进制文件差异无法按行展开", color = palette.textMuted, fontSize = DeskType.micro)
        return
    }
    val lines = change.diff.lines
    val preview = remember(lines) {
        lines.filter { it.type != DiffLineType.CONTEXT }.take(6).ifEmpty { lines.take(3) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        preview.forEach { line ->
            val fg = when (line.type) {
                DiffLineType.ADDED -> palette.cdp
                DiffLineType.DELETED -> palette.danger
                DiffLineType.CONTEXT -> palette.textMuted
            }
            Row(Modifier.fillMaxWidth().background(when (line.type) {
                DiffLineType.ADDED -> palette.diffAddBg
                DiffLineType.DELETED -> palette.diffDelBg
                DiffLineType.CONTEXT -> androidx.compose.ui.graphics.Color.Transparent
            }).padding(horizontal = 4.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (line.type) { DiffLineType.ADDED -> "+"; DiffLineType.DELETED -> "-"; else -> " " },
                    color = fg, fontSize = DeskType.micro, fontFamily = MonoFamily, fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(12.dp),
                )
                Text(line.text.ifBlank { " " }, color = palette.textSecondary, fontSize = DeskType.micro, fontFamily = MonoFamily,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        if (lines.size > preview.size) {
            Text("共 ${lines.size} 行差异 · 点击在编辑器中查看", color = palette.textMuted, fontSize = DeskType.micro)
        }
    }
}