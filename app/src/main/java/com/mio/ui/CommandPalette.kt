package com.mio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.ThreadSearch
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.state.WorkbenchTab
import com.mio.state.isPhone
import com.mio.state.isShown
import com.mio.state.toolVisible
import com.mio.ui.command.*
import com.mio.ui.components.DeskModalDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Entry(val title: String, val hint: String, val filePath: String? = null, val header: String? = null, val enabled: Boolean = true, val run: () -> Unit)

@Composable
internal fun CommandPalette(graph: AppGraph) {
    val only = remember { graph.shell.state.value.commandsOnly }
    SearchChooser(if (only) "输入命令名称、英文或快捷键" else "搜索命令、会话或消息正文", { graph.shell.setCommands(false) }) { query ->
        commandEntries(graph, query, only)
    }
}

@Composable
private fun commandEntries(graph: AppGraph, query: String, only: Boolean): List<Entry> {
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val recents = remember { CommandRecents(context) }
    val commands = remember { graph.commands().filter { it.id != "palette" && it.id != "commands" } }
    val shell = remember { graph.shell.state.value }
    val search by produceState("" to emptyList<ThreadSearch.Hit>(), query, threads) {
        if (only) return@produceState
        val needle = query
        val snapshot = threads
        value = needle to withContext(Dispatchers.Default) {
            val live = snapshot.filterNot { it.archived || it.isDraft }
            if (needle.isBlank()) live.sortedByDescending { it.updatedAt }.take(12).map { ThreadSearch.Hit(it, null, null) }
            else ThreadSearch.search(live, needle)
        }
    }
    fun entry(command: Command, header: String?) = Entry(command.title, command.blocked ?: command.shortcut, header = header, enabled = command.blocked == null) {
        recents.add(command.id)
        graph.execute(command)
    }
    val found = remember(query, commands) {
        if (query.isBlank()) {
            val near = shell.activeTab.takeIf { if (shell.isPhone) shell.toolVisible else shell.isShown(it) } ?: WorkbenchTab.CHAT
            var last: String? = null
            suggestCommands(commands, recents.read(), near).filter { only || it.first == "最近使用" || it.first == "当前窗口" }
                .map { (header, command) -> entry(command, header.takeIf { it != last }).also { last = header } }
        } else rankCommands(commands, query).map { entry(it, null) }
    }
    val hits = if (!only && search.first == query) search.second else emptyList()
    return found + hits.mapIndexed { index, hit ->
        Entry(hit.thread.title, hit.snippet ?: projects.find { it.id == hit.thread.projectId }?.name.orEmpty(), header = if (index == 0) "会话" else null) {
            graph.shell.locateMessage(hit.thread.id, hit.messageId)
            graph.threads.selectThread(hit.thread.id)
            graph.shell.revealChat()
        }
    }
}

@Composable
internal fun SearchChooser(
    hint: String,
    dismiss: () -> Unit,
    rows: @Composable (String) -> List<Entry>,
) {
    val palette = LocalDeskPalette.current
    var input by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue()) }
    val query = input.text
    var selected by remember(query) { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val entries = rows(query)
    var action by remember { mutableStateOf<(() -> Unit)?>(null) }
    DeskModalDialog({
        dismiss()
        action?.invoke()
    }, Modifier.widthIn(max = 560.dp).fillMaxWidth(0.94f)) { close ->
        fun choose(index: Int) {
            if (action != null) return
            action = entries.getOrNull(index)?.takeIf { it.enabled }?.run ?: return
            close()
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
        LaunchedEffect(selected, entries.size) {
            if (entries.isNotEmpty()) {
                selected = selected.coerceIn(entries.indices)
                val visible = list.layoutInfo.visibleItemsInfo
                if (visible.none { it.index == selected && it.offset + it.size <= list.layoutInfo.viewportEndOffset }) {
                    list.scrollToItem(selected)
                }
            }
        }
        BasicTextField(
            input, { input = it }, singleLine = true,
            textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.body),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {
                // 输入法选词期间的方向键与回车留给输入法。
                if (it.type != KeyEventType.KeyDown || input.composition != null) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionDown -> selected = (selected + 1) % entries.size.coerceAtLeast(1)
                    Key.DirectionUp -> selected = if (selected == 0) entries.lastIndex.coerceAtLeast(0) else selected - 1
                    Key.Enter, Key.NumPadEnter -> choose(selected)
                    Key.Escape -> close()
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.padding(8.dp),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Text(hint, color = palette.textMuted, fontSize = DeskType.body)
                    inner()
                }
            },
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp).weight(1f, fill = false), state = list) {
            if (entries.isEmpty()) item { Text("没有匹配项", color = palette.textMuted) }
            items(entries.size) { index ->
                val entry = entries[index]
                entry.header?.let { Text(it, Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp), color = palette.textMuted, fontSize = DeskType.caption) }
                val selection = androidx.compose.animation.animateColorAsState(
                    if (index == selected) palette.accentSoft else Color.Transparent,
                    com.mio.motion.deskTween(140), label = "命令选中",
                )
                Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).clip(RoundedCornerShape(10.dp))
                    .background(selection.value)
                    .clickable { choose(index) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    entry.filePath?.let { com.mio.ui.components.FileSymbol(it, 18.dp) }
                    Text(entry.title, Modifier.weight(1f), color = if (entry.enabled) palette.textPrimary else palette.textMuted, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(entry.hint, Modifier.widthIn(max = 180.dp), color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text("↑ ↓  选择     Enter  打开     Esc  关闭", color = palette.textMuted, fontSize = DeskType.caption)
    }
}
