package com.mio.ui.code

import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.OpenableColumns
import com.mio.AppGraph
import com.mio.ui.quote.quoteCode
import com.mio.core.model.DiffLineType
import com.mio.core.model.FileDiff
import com.mio.core.model.WorkspaceFile
import com.mio.data.workspace.LineDiff
import com.mio.motion.deskTween
import com.mio.motion.retainedSwitch
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.DeskDivider
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.DeskModalDialog
import com.mio.ui.components.DeskPill
import com.mio.ui.components.EmptyHint
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.DeskDivider
import com.mio.ui.settings.SettingsChoice
import com.mio.ui.settings.SettingsField
import kotlin.math.abs
import com.mio.theme.DeskType
import androidx.compose.runtime.key

private enum class EditorMode { EDIT, DIFF }

@Composable
fun CodeTabPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val editor by graph.fileBrowser.editor.collectAsState()
    val browserGraph = remember(graph, editor) { graph.copy(workspace = editor) }
    FileEditorPane(browserGraph, modifier)
}

@Composable
private fun FileEditorPane(graph: AppGraph, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val state by graph.workspace.state.collectAsState()
    val syncStates by graph.workspaceManager.syncStates.collectAsState()
    val syncedAt = syncStates[state.projectId]?.lastSyncAt ?: 0L
    LaunchedEffect(state.projectId, syncedAt) {
        graph.workspace.refreshAfterSync(state.projectId, syncedAt)
    }
    var notified by remember(state.projectId) { mutableStateOf<String?>(null) }
    // 新建、删除、改名、移动、保存与冲突结果同时给一条轻量提示，不必只盯顶部状态文字。
    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        if (message == notified) return@LaunchedEffect
        notified = message
        if (shouldToastWorkspaceResult(message)) graph.shell.showToast(message)
    }
    var op by remember(state.projectId) { mutableStateOf<FileOp?>(null) }
    var opInput by remember { mutableStateOf("") }
    var deleteTarget by remember(state.projectId) { mutableStateOf<String?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment ?: "导入文件"
            graph.workspace.importFromUri(uri, name, context)
        }
    }
    val split = remember { ExplorerSplit() }
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DeskIconButton(Icons.Rounded.AccountTree, if (split.visible) "隐藏文件树" else "显示文件树",
                { split.visible = !split.visible }, selected = split.visible, size = 28.dp, iconSize = 16.dp)
            DeskPill("⎇ ${state.git.branch}", background = palette.low, border = palette.subtle, color = palette.textSecondary)
            Text("+${state.git.totalAdded}", color = palette.cdp, fontSize = DeskType.caption, fontFamily = MonoFamily)
            Text("-${state.git.totalDeleted}", color = palette.danger, fontSize = DeskType.caption, fontFamily = MonoFamily)
            if (state.loading) Text("刷新中…", color = palette.textMuted, fontSize = DeskType.caption)
            state.statusMessage?.let {
                Text(it, color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } ?: Spacer(Modifier.weight(1f))
            if (state.editorDirty) {
                Text(
                    "未保存",
                    color = palette.claudeAccent,
                    fontSize = DeskType.caption,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.claudeAccent.copy(alpha = 0.15f)).padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            DeskIconButton(Icons.Rounded.Refresh, "刷新工作区", { graph.workspace.refresh(true) }, size = 28.dp, iconSize = 15.dp)
            if (state.editorEditable && state.selectedPath != null) {
                val saveBackground by animateColorAsState(if (state.editorDirty) palette.accent else palette.high, deskTween(150), label = "保存按钮背景")
                val saveForeground by animateColorAsState(if (state.editorDirty) palette.onAccent else palette.textMuted, deskTween(150), label = "保存按钮文字")
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(saveBackground)
                        .clickable(enabled = state.editorDirty) { graph.workspace.saveEditor() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("保存", color = saveForeground, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        DeskDivider()
        EditorTabStrip(graph, state)
        ExplorerSplitPane(split, Modifier.weight(1f).fillMaxWidth(), tree = {
            Box(Modifier.retainedSwitch(state.projectId, direction = 2)) {
                key(state.projectId) {
                    Explorer(graph, state, onOperation = { operation, initial ->
                        op = operation
                        opInput = initial
                    }, onDelete = { deleteTarget = it }, onImport = { importer.launch(arrayOf("*/*")) })
                }
            }
        }) {
            EditorPane(
                graph = graph,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
    op?.let { operation ->
        if (operation.title.startsWith("新建")) {
            NewEntryDialog(graph, operation, state.projectName) { op = null }
            return@let
        }
        DeskModalDialog(onDismissRequest = { op = null }, modifier = Modifier.widthIn(min = 340.dp, max = 460.dp)) { close ->
                    Text(operation.title, color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                    SettingsField(
                        label = if (operation.title.startsWith("重命名")) "新名称" else "工作区相对路径",
                        value = opInput, onValueChange = { opInput = it }, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsChoice("取消", false, close, Modifier.weight(1f))
                        SettingsChoice("确定", true, {
                            val input = opInput.trim()
                            when {
                                input.isEmpty() -> graph.shell.showToast("请输入名称或路径")
                                operation.title == "重命名" -> operation.source?.let { src ->
                                    val target = if ('/' in src) src.substringBeforeLast('/') + "/" + input else input
                                    if (graph.workspace.renameEntry(src, target)) close()
                                }
                                operation.title.startsWith("复制") -> operation.source?.let { if (graph.workspace.copyEntry(it, input)) close() }
                                operation.title.startsWith("移动") -> operation.source?.let { if (graph.workspace.moveEntry(it, input)) close() }
                            }
                        }, Modifier.weight(1f))
                    }
        }
    }
    deleteTarget?.let { path ->
        DeskModalDialog(onDismissRequest = { deleteTarget = null }, modifier = Modifier.widthIn(min = 340.dp, max = 460.dp)) { close ->
                    Text("确认删除", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                    Text("将永久删除工作区中的 $path 及其子项，无法撤销。此操作只作用于当前工作区，外部源目录需在同步时按冲突/保留策略处理。", color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 21.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsChoice("取消", false, close, Modifier.weight(1f))
                        SettingsChoice("确认删除", false, { graph.workspace.deleteEntry(path); close() }, Modifier.weight(1f))
                    }
        }
    }
}

@Composable
private fun EditorPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val state by graph.workspace.state.collectAsState()
    val path = state.selectedPath
    var mode by remember(path) { mutableStateOf(EditorMode.EDIT) }
    // 有改动时默认只展示更改附近行，可在“仅看更改”和“完整编辑”间双向切换，内容始终来自同一份编辑草稿。
    var compact by remember(path) { mutableStateOf(true) }
    var modeDir by remember(path) { mutableIntStateOf(0) }

    if (path == null) {
        EmptyHint("选择文件或按 Ctrl P 快速打开", modifier.fillMaxSize())
        return
    }

    val diff = state.selectedDiff
    val changed = remember(diff) { diff?.let(LineDiff::changedNewLineNumbers).orEmpty() }
    val showFold = mode == EditorMode.EDIT && diff != null && changed.isNotEmpty() && compact
    // 文件或视图切换由 retainedSwitch 做旧画面交叉淡化，不并排挂两套编辑器。
    val contentKey = Triple(path, mode, showFold)
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(path, color = palette.textPrimary, fontFamily = MonoFamily, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            state.selectedDiff?.let { diff ->
                Text("+${diff.added}", color = palette.cdp, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Text("-${diff.deleted}", color = palette.danger, fontSize = DeskType.caption, fontFamily = MonoFamily)
                if (!diff.isBinary) {
                    ModeButton("编辑", mode == EditorMode.EDIT) { if (mode != EditorMode.EDIT) { modeDir = -1; mode = EditorMode.EDIT } }
                    ModeButton("差异", mode == EditorMode.DIFF) { if (mode != EditorMode.DIFF) { modeDir = 1; mode = EditorMode.DIFF } }
                }
                if (mode == EditorMode.EDIT && changed.isNotEmpty()) {
                    ModeButton(if (compact) "完整编辑" else "仅看更改", false) { modeDir = 0; compact = !compact }
                }
            }
        }
        DeskDivider()
        AnimatedVisibility(
            visible = state.editorExternalConflict,
            enter = fadeIn(deskTween(150)) + slideInVertically(deskTween(190)) { -it / 2 },
            exit = fadeOut(deskTween(120)) + slideOutVertically(deskTween(140)) { -it / 2 },
        ) {
            EditorConflictBanner(graph, state.editorText, graph.workspace::reloadSelected)
        }
        Box(
            Modifier.fillMaxSize().retainedSwitch(
                target = contentKey,
                // 编辑器读取完成（差异模式等差异数据）再交叉淡化，超时由 retainedSwitch 自行兜底。
                ready = mode == EditorMode.DIFF || state.editorEditable,
                direction = modeDir,
            )
        ) {
            if (!state.editorEditable) {
                EmptyHint("二进制文件，请在 Office Tab 预览或用…打开", Modifier.fillMaxSize())
            } else when (mode) {
                EditorMode.DIFF -> DiffFullList(diff, Modifier.fillMaxSize())
                EditorMode.EDIT -> if (showFold) {
                    FoldedCodePreview(
                        text = state.editorText,
                        changedLines = changed,
                        onExpand = { modeDir = 0; compact = false },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CodeTextField(
                        text = state.editorText,
                        onTextChange = graph.workspace::onEditorChange,
                        language = languageFor(path),
                        modifier = Modifier.fillMaxSize(),
                        quote = { text, range -> graph.workspace.quoteCode(path, text, range) },
                    )
                }
            }
        }
    }
}

/** 保存冲突横幅：说明草稿与磁盘的关系，提供重新加载或复制草稿，不自动覆盖任何一方。 */
@Composable
private fun EditorConflictBanner(graph: AppGraph, draft: String, onReload: () -> Unit) {
    val palette = LocalDeskPalette.current
    val clipboard = LocalClipboardManager.current
    Row(
        modifier = Modifier.fillMaxWidth().background(palette.approval.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("保存冲突：磁盘文件已被外部修改", color = palette.approval, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
            Text("编辑器里的草稿仍保留，未覆盖磁盘；重新加载会丢弃当前草稿。", color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("复制草稿", color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                clipboard.setText(AnnotatedString(draft))
                graph.shell.showToast("已复制编辑草稿")
            }.padding(horizontal = 8.dp, vertical = 4.dp))
        Text("重新加载", color = palette.approval, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.approval.copy(alpha = 0.18f)).clickable(onClick = onReload).padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    val background by animateColorAsState(if (selected) palette.accentSoft else Color.Transparent, deskTween(140), label = "编辑模式背景")
    val color by animateColorAsState(if (selected) palette.accent else palette.textMuted, deskTween(140), label = "编辑模式文字")
    Text(
        label,
        color = color,
        fontSize = DeskType.caption,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(background).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** 只有文件管理、保存冲突等结果才弹轻量提示；日常刷新、保存成功保持安静。 */
private fun shouldToastWorkspaceResult(message: String): Boolean =
    message.startsWith("已新建") || message.startsWith("已重命名") || message.startsWith("已复制") ||
        message.startsWith("已删除") || message.startsWith("已导入") || message.startsWith("操作失败") ||
        message.startsWith("导入失败") || message.startsWith("保存失败") || message.startsWith("请先保存") ||
        message.startsWith("文件已被") || message.startsWith("检测到外部修改")

@Composable
private fun FoldedCodePreview(
    text: String,
    changedLines: Set<Int>,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val lines = remember(text) { text.split('\n') }
    val zeroChanged = remember(changedLines) { changedLines.map { it - 1 }.toSet() }
    val visible = remember(lines, zeroChanged) {
        BooleanArray(lines.size) { index -> zeroChanged.any { abs(it - index) <= 2 } }
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        var index = 0
        while (index < lines.size) {
            if (visible.getOrElse(index) { true }) {
                val changed = index in zeroChanged
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (changed) palette.diffAddBg else Color.Transparent).padding(vertical = 1.dp),
                ) {
                    Text("${index + 1}", color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily, textAlign = TextAlign.End, modifier = Modifier.width(42.dp).padding(end = 8.dp))
                    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        Text(lines[index], color = palette.textPrimary, fontSize = DeskType.detail, lineHeight = 20.sp, fontFamily = MonoFamily)
                    }
                }
                index++
            } else {
                var end = index
                while (end < lines.size && !visible.getOrElse(end) { true }) end++
                val hidden = (end - index).coerceAtLeast(1)
                Text(
                    "⌃ 已折叠 $hidden 行未修改内容 · 点击展开完整编辑器",
                    color = palette.accent,
                    fontSize = DeskType.caption,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(8.dp)).background(palette.low).clickable(onClick = onExpand).padding(horizontal = 10.dp, vertical = 7.dp),
                )
                index = end
            }
        }
    }
}

@Composable
private fun DiffFullList(diff: FileDiff?, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    if (diff == null) {
        EmptyHint("该文件相对 HEAD 没有差异", modifier)
        return
    }
    if (diff.isBinary) {
        EmptyHint("二进制文件差异无法按行展开", modifier)
        return
    }
    LazyColumn(modifier.background(palette.lowest), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp)) {
        items(diff.lines) { line ->
            val bg = when (line.type) {
                DiffLineType.ADDED -> palette.diffAddBg
                DiffLineType.DELETED -> palette.diffDelBg
                DiffLineType.CONTEXT -> Color.Transparent
            }
            val fg = when (line.type) {
                DiffLineType.ADDED -> palette.cdp
                DiffLineType.DELETED -> palette.danger
                DiffLineType.CONTEXT -> palette.textMuted
            }
            Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = 4.dp, vertical = 1.dp)) {
                Text(line.oldLine?.toString().orEmpty(), color = palette.textMuted, fontSize = DeskType.micro, fontFamily = MonoFamily, textAlign = TextAlign.End, modifier = Modifier.width(34.dp))
                Text(line.newLine?.toString().orEmpty(), color = palette.textMuted, fontSize = DeskType.micro, fontFamily = MonoFamily, textAlign = TextAlign.End, modifier = Modifier.width(34.dp))
                Text(
                    when (line.type) { DiffLineType.ADDED -> "+"; DiffLineType.DELETED -> "-"; else -> " " },
                    color = fg,
                    fontSize = DeskType.caption,
                    fontFamily = MonoFamily,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(16.dp).padding(start = 4.dp),
                )
                Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    Text(line.text, color = if (line.type == DiffLineType.CONTEXT) palette.textSecondary else palette.textPrimary, fontSize = DeskType.caption, lineHeight = 18.sp, fontFamily = MonoFamily)
                }
            }
        }
    }
}

@Composable
private fun CodeTextField(
    text: String,
    onTextChange: (String) -> Unit,
    language: String,
    modifier: Modifier = Modifier,
    quote: (String, androidx.compose.ui.text.TextRange) -> com.mio.ui.quote.QuotePayload?,
) {
    val palette = LocalDeskPalette.current
    val transformation = remember(language, palette.dshAccent, palette.textMuted, palette.claudeAccent, palette.cdp) {
        CodeSyntaxTransformation(language, palette)
    }
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(text)) }
    val shown = if (field.text == text) field else androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(field.selection.end.coerceAtMost(text.length)))
    val lineNumbers = remember(text) { (1..(text.count { it == '\n' } + 1)).joinToString("\n") }
    Box(modifier) { Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
        Row(Modifier.padding(12.dp)) {
            Text(
                lineNumbers,
                color = palette.textMuted,
                fontSize = DeskType.detail,
                lineHeight = 20.sp,
                fontFamily = MonoFamily,
                textAlign = TextAlign.End,
                modifier = Modifier.width(42.dp).padding(end = 10.dp),
            )
            BasicTextField(
                value = shown,
                onValueChange = { next -> field = next; if (next.text != text) onTextChange(next.text) },
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 20.sp, fontFamily = MonoFamily),
                cursorBrush = SolidColor(palette.accent),
                visualTransformation = transformation,
                modifier = Modifier.widthIn(min = 700.dp),
            )
        }
    }
        androidx.compose.animation.AnimatedVisibility(!shown.selection.collapsed, Modifier.align(Alignment.BottomEnd).padding(12.dp),
            enter = androidx.compose.animation.fadeIn(deskTween(140)), exit = androidx.compose.animation.fadeOut(deskTween(110))) {
            com.mio.ui.QuoteHandle("引用到对话") { quote(shown.text, shown.selection) }
        }
    }
}

private data class StyleInterval(val start: Int, val end: Int, val style: SpanStyle)

private class CodeSyntaxTransformation(private val language: String, palette: com.mio.theme.DeskPalette) : VisualTransformation {
    private val dark = palette.base.luminance() < .45f
    private fun tone(night: Long, day: Long) = SpanStyle(color = Color(if (dark) night else day))
    private val comment = tone(0xFF83AD69, 0xFF48743C)
    private val stringStyle = tone(0xFFCE9178, 0xFFA03519)
    private val keyword = tone(0xFF69B4EE, 0xFF1755AC)
    private val number = tone(0xFFB5CEA8, 0xFF197455)
    private val type = tone(0xFF4EC9B0, 0xFF007673)
    private val call = tone(0xFFDCDCAA, 0xFF795511)
    private val heading = keyword.copy(fontWeight = FontWeight.Bold)

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val intervals = mutableListOf<StyleInterval>()
        fun collect(regex: Regex, style: SpanStyle) {
            regex.findAll(raw).forEach { match ->
                if (match.range.first < match.range.last + 1) intervals += StyleInterval(match.range.first, match.range.last + 1, style)
            }
        }
        if (language == "markdown") {
            collect(Regex("""\[[^]\n]+]\([^)\n]+\)"""), keyword.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
            collect(Regex("""\*\*[^*\n]+\*\*"""), SpanStyle(fontWeight = FontWeight.Bold))
            collect(Regex("""(?m)^\s*(?:>|[*+-] |\d+\. )"""), comment)
            collect(Regex("""</?[\w-]+|/?>"""), type)
            collect(Regex(""""[^"\n]*""""), stringStyle)
            raw.lineSequence().fold(0) { offset, line ->
                if (line.startsWith("#")) intervals += StyleInterval(offset, offset + line.length, heading)
                Regex("`[^`]+`").findAll(line).forEach { intervals += StyleInterval(offset + it.range.first, offset + it.range.last + 1, stringStyle) }
                offset + line.length + 1
            }
        } else if (language != "csv") {
            collect(Regex("//[^\\n]*|/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), comment)
            collect(Regex("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"), stringStyle)
            if (language in setOf("python", "shell", "ruby", "yaml")) collect(Regex("#[^\\n]*"), comment)
            if (language == "sql") collect(Regex("--[^\\n]*"), comment)
            val words = when (language) {
                "sql" -> setOf("select","from","where","join","on","group","by","order","as","insert","into","update","set","and","or","limit","create","table","null")
                "shell", "ruby" -> setOf("def","do","done","end","in","then","if","fi","else","for","export","function","return")

                "kotlin" -> setOf("fun", "val", "var", "if", "else", "when", "for", "while", "return", "class", "data", "object", "package", "import", "private", "internal", "suspend", "true", "false", "null")
                "json" -> setOf("true", "false", "null")
                "clojure" -> setOf("ns", "def", "defn", "let", "fn", "if", "do", "when", "loop", "recur", "true", "false", "nil")
                "python" -> setOf("def", "from", "import", "as", "for", "while", "if", "elif", "else", "return", "class", "True", "False", "None", "in")
                "systems" -> setOf("int", "void", "auto", "char", "double", "float", "if", "else", "for", "while", "return", "fn", "func", "let", "mut", "pub", "struct", "impl", "class", "package", "import", "include", "true", "false")
                "functional" -> setOf("module", "import", "data", "def", "defmodule", "end", "do", "fn", "case", "of", "where", "let", "in", "if", "else", "then")
                else -> setOf("if", "else", "for", "while", "return", "class", "function", "const", "let", "true", "false", "null")
            }
            collect(Regex((if (language == "sql") "(?i)" else "") + "\\b(${words.joinToString("|")})\\b"), keyword)
            collect(Regex("\\b\\d+(?:\\.\\d+)?\\b"), number)
        }
        if (language !in setOf("csv", "markdown")) {
            collect(Regex("""\b[A-Z][A-Za-z0-9_]*\b"""), type)
            collect(Regex("""\b[A-Za-z_]\w*(?=\s*\()"""), call)
            collect(Regex("""@\w+"""), number)
        }
        val builder = AnnotatedString.Builder().apply { append(raw) }
        val covered = java.util.BitSet(raw.length)
        intervals.forEach { interval ->
            val next = covered.nextSetBit(interval.start)
            if (next < 0 || next >= interval.end) {
                builder.addStyle(interval.style, interval.start, interval.end)
                covered.set(interval.start, interval.end)
            }
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }
}

private fun languageFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "kt", "kts" -> "kotlin"
    "clj", "cljs", "edn", "cljc" -> "clojure"
    "py", "pyi" -> "python"
    "asm", "c", "cpp", "h", "hpp", "m", "rs", "swift", "go", "cs", "java" -> "systems"
    "hs", "erl", "ex", "exs", "jl", "scala" -> "functional"
    "json" -> "json"
    "md", "markdown" -> "markdown"
    "csv" -> "csv"
    "sql" -> "sql"
    "sh", "ps1", "bash" -> "shell"
    "rb" -> "ruby"
    "yaml", "yml" -> "yaml"
    "xml", "html", "htm" -> "xml"
    else -> "text"
}
