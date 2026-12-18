package com.deskone.ui.code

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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import com.deskone.AppGraph
import com.deskone.core.model.DiffLineType
import com.deskone.core.model.FileDiff
import com.deskone.core.model.WorkspaceFile
import com.deskone.data.workspace.LineDiff
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.DeskPill
import com.deskone.ui.components.EmptyHint
import kotlin.math.abs
import com.deskone.theme.DeskType

private enum class EditorMode { EDIT, DIFF }

@Composable
fun CodeTabPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val state by graph.workspace.state.collectAsState()
    Column(modifier.background(palette.base)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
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
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (state.editorDirty) palette.accent else palette.high)
                        .clickable(enabled = state.editorDirty) { graph.workspace.saveEditor() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("保存", color = if (state.editorDirty) palette.onAccent else palette.textMuted, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        DeskDivider()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FileTreePane(
                files = state.files,
                selectedPath = state.selectedPath,
                onSelect = graph.workspace::openFile,
                modifier = Modifier.width(186.dp).fillMaxHeight().background(palette.low),
            )
            Box(Modifier.width(1.dp).fillMaxHeight().background(palette.subtle))
            EditorPane(
                graph = graph,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

private class MutableFileNode(val name: String, val path: String, val isDir: Boolean) {
    val children = linkedMapOf<String, MutableFileNode>()
    fun freeze(): FileNode = FileNode(name, path, isDir, children.values.map { it.freeze() }.sortedWith(compareBy<FileNode>({ !it.isDir }, { it.name.lowercase() })))
}

private data class FileNode(val name: String, val path: String, val isDir: Boolean, val children: List<FileNode>)

private fun buildFileTree(files: List<WorkspaceFile>): List<FileNode> {
    val root = MutableFileNode("", "", true)
    files.forEach { file ->
        val parts = file.relativePath.split('/')
        var current = root
        var prefix = ""
        parts.forEachIndexed { index, part ->
            prefix = if (prefix.isEmpty()) part else "$prefix/$part"
            val isDir = index < parts.lastIndex
            current = current.children.getOrPut(part) { MutableFileNode(part, prefix, isDir) }
        }
    }
    return root.freeze().children
}

@Composable
private fun FileTreePane(
    files: List<WorkspaceFile>,
    selectedPath: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val nodes = remember(files) { buildFileTree(files) }
    val collapsed = remember { mutableStateOf(setOf<String>()) }
    Column(modifier.padding(vertical = 6.dp)) {
        Text(
            "工作区文件",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            nodes.forEach { node ->
                FileNodeRow(node, 0, collapsed.value, selectedPath, onSelect, { path ->
                    collapsed.value = if (path in collapsed.value) collapsed.value - path else collapsed.value + path
                })
            }
        }
    }
}

@Composable
private fun FileNodeRow(
    node: FileNode,
    depth: Int,
    collapsed: Set<String>,
    selectedPath: String?,
    onSelect: (String) -> Unit,
    onToggle: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val pad = (8 + depth * 12).dp
    if (node.isDir) {
        val isCollapsed = node.path in collapsed
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggle(node.path) }.padding(start = pad, end = 8.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(
                if (isCollapsed) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(14.dp),
            )
            androidx.compose.material3.Icon(Icons.Rounded.Folder, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(node.name, color = palette.textSecondary, fontSize = DeskType.caption, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!isCollapsed) node.children.forEach { FileNodeRow(it, depth + 1, collapsed, selectedPath, onSelect, onToggle) }
    } else {
        val selected = node.path == selectedPath
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 5.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) palette.high else Color.Transparent)
                .clickable { onSelect(node.path) }
                .padding(start = (pad.value - 5f + 18f).dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                node.name,
                color = if (selected) palette.textPrimary else palette.textSecondary,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun EditorPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val state by graph.workspace.state.collectAsState()
    val path = state.selectedPath
    var mode by remember(path) { mutableStateOf(EditorMode.EDIT) }
    var expanded by remember(path) { mutableStateOf(false) }

    if (path == null) {
        EmptyHint("从左侧文件树选择文件，或在 Git 变更树中跳转", modifier.fillMaxSize())
        return
    }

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
                    ModeButton("编辑", mode == EditorMode.EDIT) { mode = EditorMode.EDIT }
                    ModeButton("差异", mode == EditorMode.DIFF) { mode = EditorMode.DIFF }
                }
            }
        }
        DeskDivider()
        if (!state.editorEditable) {
            EmptyHint("二进制文件，请在 Office Tab 预览或分屏精修", Modifier.fillMaxSize())
        } else when (mode) {
            EditorMode.DIFF -> DiffFullList(state.selectedDiff, Modifier.fillMaxSize())
            EditorMode.EDIT -> {
                val diff = state.selectedDiff
                val changed = remember(diff) { diff?.let(LineDiff::changedNewLineNumbers).orEmpty() }
                if (diff != null && changed.isNotEmpty() && !expanded) {
                    FoldedCodePreview(
                        text = state.editorText,
                        changedLines = changed,
                        onExpand = { expanded = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CodeTextField(
                        text = state.editorText,
                        onTextChange = graph.workspace::onEditorChange,
                        language = languageFor(path),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        label,
        color = if (selected) palette.accent else palette.textMuted,
        fontSize = DeskType.caption,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (selected) palette.accentSoft else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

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
) {
    val palette = LocalDeskPalette.current
    val transformation = remember(language, palette.dshAccent, palette.textMuted, palette.claudeAccent, palette.cdp) {
        CodeSyntaxTransformation(language, palette)
    }
    val lineNumbers = remember(text) { (1..(text.count { it == '\n' } + 1)).joinToString("\n") }
    Box(modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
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
                value = text,
                onValueChange = onTextChange,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 20.sp, fontFamily = MonoFamily),
                cursorBrush = SolidColor(palette.accent),
                visualTransformation = transformation,
                modifier = Modifier.widthIn(min = 700.dp),
            )
        }
    }
}

private data class StyleInterval(val start: Int, val end: Int, val style: SpanStyle)

private class CodeSyntaxTransformation(private val language: String, palette: com.deskone.theme.DeskPalette) : VisualTransformation {
    private val comment = SpanStyle(color = palette.textMuted)
    private val stringStyle = SpanStyle(color = palette.cdp)
    private val keyword = SpanStyle(color = palette.dshAccent, fontWeight = FontWeight.SemiBold)
    private val number = SpanStyle(color = palette.claudeAccent)
    private val heading = SpanStyle(color = palette.dshAccent, fontWeight = FontWeight.SemiBold)

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val intervals = mutableListOf<StyleInterval>()
        fun collect(regex: Regex, style: SpanStyle) {
            regex.findAll(raw).forEach { match ->
                if (match.range.first < match.range.last + 1) intervals += StyleInterval(match.range.first, match.range.last + 1, style)
            }
        }
        if (language == "markdown") {
            raw.lineSequence().fold(0) { offset, line ->
                if (line.startsWith("#")) intervals += StyleInterval(offset, offset + line.length, heading)
                Regex("`[^`]+`").findAll(line).forEach { intervals += StyleInterval(offset + it.range.first, offset + it.range.last + 1, stringStyle) }
                offset + line.length + 1
            }
        } else if (language != "csv") {
            collect(Regex("//[^\\n]*|/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), comment)
            collect(Regex("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"), stringStyle)
            val words = when (language) {
                "kotlin" -> setOf("fun", "val", "var", "if", "else", "when", "for", "while", "return", "class", "data", "object", "package", "import", "private", "internal", "suspend", "true", "false", "null")
                "json" -> setOf("true", "false", "null")
                else -> setOf("if", "else", "for", "while", "return", "class", "function", "const", "let", "true", "false", "null")
            }
            collect(Regex("\\b(${words.joinToString("|")})\\b"), keyword)
            collect(Regex("\\b\\d+(?:\\.\\d+)?\\b"), number)
        }
        val builder = AnnotatedString.Builder().apply { append(raw) }
        val accepted = mutableListOf<IntRange>()
        intervals.forEach { interval ->
            val range = interval.start until interval.end
            if (accepted.none { it.first < interval.end && interval.start <= it.last }) {
                builder.addStyle(interval.style, interval.start, interval.end)
                accepted += range
            }
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }
}

private fun languageFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "kt", "kts" -> "kotlin"
    "json" -> "json"
    "md", "markdown" -> "markdown"
    "csv" -> "csv"
    "xml", "html", "htm" -> "xml"
    else -> "text"
}