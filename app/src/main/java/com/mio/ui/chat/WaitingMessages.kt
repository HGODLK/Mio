package com.mio.ui.chat

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.motion.deskTween
import com.mio.theme.*
import com.mio.ui.components.GlassPrompt
import com.mio.ui.settings.SettingsField

@Composable
internal fun WaitingMessages(graph: AppGraph, thread: String) {
    val queue = graph.agent.waiting
    val all by queue.state.collectAsState()
    val items = all[thread].orEmpty()
    var editing by remember(thread) { mutableStateOf<String?>(null) }
    val palette = LocalDeskPalette.current
    val shape = RoundedCornerShape(16.dp)
    AnimatedVisibility(items.isNotEmpty(),
        enter = expandVertically(deskTween(240), expandFrom = Alignment.Bottom) + fadeIn(deskTween(180)),
        exit = shrinkVertically(deskTween(200), shrinkTowards = Alignment.Bottom) + fadeOut(deskTween(150))) {
        val retained = remember(thread) { mutableStateOf(items) }
        if (items.isNotEmpty()) SideEffect { retained.value = items }
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(shape)
            .background(palette.base).border(1.dp, palette.subtle, shape)
            .animateContentSize(deskTween(220), alignment = Alignment.BottomCenter)
            .heightIn(max = 156.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 3.dp)) {
            items.ifEmpty { retained.value }.forEach { item ->
                key(item.id) {
                    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Schedule, "排队中", Modifier.size(14.dp), tint = palette.textMuted)
                        Text(item.text.ifBlank { "图片 × ${item.images.size}" }, Modifier.weight(1f).padding(horizontal = 8.dp),
                            color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("↪ 引导", Modifier.clickable { graph.agent.guide(thread, item.id) }.padding(8.dp),
                            color = palette.textSecondary, fontSize = DeskType.detail)
                        Icon(Icons.Rounded.Delete, "删除", Modifier.size(34.dp).clickable { queue.remove(thread, item.id) }.padding(9.dp), tint = palette.textMuted)
                        Icon(Icons.Rounded.Edit, "编辑", Modifier.size(34.dp).clickable { editing = item.id }.padding(9.dp), tint = palette.textMuted)
                    }
                }
            }
        }
    }
    val target = items.find { it.id == editing } ?: return
    DisposableEffect(thread, target.id) {
        queue.editing.add(thread)
        onDispose { graph.agent.finishWaitingEdit(thread) }
    }
    var text by remember(target.id) { mutableStateOf(target.text) }
    GlassPrompt(
        onDismissRequest = { editing = null },
        title = { Text("编辑排队消息") },
        text = { SettingsField("消息", text, { text = it }, Modifier.fillMaxWidth(), singleLine = false) },
        confirmButton = { close -> TextButton(onClick = { queue.edit(thread, target.id, text); close() },
            enabled = text.isNotBlank() || target.images.isNotEmpty()) { Text("保存") } },
        dismissButton = { close -> TextButton(onClick = close) { Text("取消") } },
    )
}
