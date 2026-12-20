package com.deskone.ui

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
import com.deskone.AppGraph
import com.deskone.core.model.ThreadSearch
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskModalDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Entry(val title: String, val hint: String, val filePath: String? = null, val run: () -> Unit)

@Composable
internal fun CommandPalette(graph: AppGraph) {
    SearchChooser("搜索命令、会话或消息正文", { graph.shell.setCommands(false) }) { query ->
        commandEntries(graph, query)
    }
}

@Composable
private fun commandEntries(graph: AppGraph, query: String): List<Entry> {
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val search by produceState("" to emptyList<ThreadSearch.Hit>(), query, threads) {
        val needle = query
        val snapshot = threads
        value = needle to withContext(Dispatchers.Default) {
            val live = snapshot.filterNot { it.archived || it.isDraft }
            if (needle.isBlank()) live.sortedByDescending { it.updatedAt }.take(12).map { ThreadSearch.Hit(it, null, null) }
            else ThreadSearch.search(live, needle)
        }
    }
    val hits = if (search.first == query) search.second else emptyList()
    val threadId by graph.threads.selectedThreadId.collectAsState()
    val current = threads.firstOrNull { it.id == threadId }
    val sessionEntries = if (current?.remoteSessionId == null) emptyList() else listOf(
        Entry("原生分叉当前对话", "截至最后一轮") {
            graph.agent.sessionAction(current.id, fork = true, graph.shell::showToast)
        },
        Entry("压缩当前上下文", "Agent") {
            graph.agent.sessionAction(current.id, fork = false, graph.shell::showToast)
        },
    )
    val active = com.deskone.ui.sidebar.activeTaskThreads(graph)
    return DesktopCommand.entries.drop(1).filter { it != DesktopCommand.TASKS || active.isNotEmpty() }.filter {
        it.title.contains(query.trim(), true) || it.shortcut.contains(query.trim(), true)
    }.map { Entry(it.title, it.shortcut) { it.run(graph) } } + sessionEntries.filter { it.title.contains(query.trim(), true) } + hits.map { hit ->
        Entry(hit.thread.title, hit.snippet ?: projects.find { it.id == hit.thread.projectId }?.name.orEmpty()) {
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
    var query by remember { mutableStateOf("") }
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
            action = entries.getOrNull(index)?.run ?: return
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
            query, { query = it }, singleLine = true,
            textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.body),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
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
                val selection = androidx.compose.animation.animateColorAsState(
                    if (index == selected) palette.accentSoft else Color.Transparent,
                    com.deskone.motion.deskTween(140), label = "命令选中",
                )
                Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).clip(RoundedCornerShape(10.dp))
                    .background(selection.value)
                    .clickable { choose(index) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    entry.filePath?.let { com.deskone.ui.components.FileSymbol(it, 18.dp) }
                    Text(entry.title, Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(entry.hint, Modifier.widthIn(max = 180.dp), color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text("↑ ↓  选择     Enter  打开     Esc  关闭", color = palette.textMuted, fontSize = DeskType.caption)
    }
}
