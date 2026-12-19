package com.deskone.ui.git

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.state.WorkbenchTab
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.theme.DeskType

@Composable
fun GitTreePopover(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val workspace by graph.workspace.state.collectAsState()
    val git = workspace.git
    var message by remember { mutableStateOf("DeskOne 工作区更新") }

    LaunchedEffect(Unit) { graph.workspace.refresh() }

    Column(
        modifier = Modifier
            .width(340.dp)
            .heightIn(max = 460.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.container)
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
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 210.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                git.files.forEach { change ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                graph.shell.selectTab(WorkbenchTab.CODE)
                                graph.workspace.openFile(change.path)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val codeColor = when (change.status) { 'A' -> palette.cdp; 'D' -> palette.danger; 'M' -> palette.claudeAccent; else -> palette.approval }
                        Text(change.status.toString(), color = codeColor, fontFamily = MonoFamily, fontSize = DeskType.caption, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text(change.path, color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("+${change.added}", color = palette.cdp, fontSize = DeskType.caption, fontFamily = MonoFamily)
                        Spacer(Modifier.width(5.dp))
                        if (change.deleted > 0) Text("-${change.deleted}", color = palette.danger, fontSize = DeskType.caption, fontFamily = MonoFamily)
                    }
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
                        textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.caption),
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