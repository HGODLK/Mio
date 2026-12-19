package com.deskone.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.*
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.state.ProviderRecord
import com.deskone.state.VisualPolicy
import com.deskone.theme.*
import com.deskone.ui.components.AnchoredPopup

@Composable
internal fun AgentModelPicker(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?, activeRecord: ProviderRecord?, setupHint: String?) {
    val palette = LocalDeskPalette.current
    var expanded by remember(thread.id, thread.backend) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val options = VisualPolicy.modelOptions(activeRecord, caps?.models.orEmpty())
    val providers by graph.providers.providers.collectAsState()
    var search by remember(expanded) { mutableStateOf("") }
    var confirm by remember(thread.id) { mutableStateOf<Pair<ProviderRecord,String>?>(null) }
    val grouped = thread.backend == AgentBackend.DSH || (activeRecord != null &&
        thread.backend in setOf(AgentBackend.CODEX, AgentBackend.CLAUDE_CODE))
    val names = remember(activeRecord) {
        activeRecord?.models.orEmpty().associate { it.id.trim() to it.displayName.ifBlank { ModelLabels.pretty(it.id) } }
    }
    val raw = ModelLabels.extractModelId(caps?.model.orEmpty())
    val modelId = if (thread.backend == AgentBackend.CLAUDE_CODE && activeRecord != null)
        NativeModelRouting.claudeSlotMap(activeRecord.models.map { it.id })[raw] ?: raw else raw
    val modelLabel = modelId.takeIf { it.isNotBlank() }?.let { id ->
        options.firstOrNull { it.id == id }?.label?.let { label -> ModelLabels.display(id, names + (id to label)) }
            ?: ModelLabels.display(id, names)
    }
    val label = modelLabel ?: if (setupHint != null) "选择模型" else
        activeRecord?.models?.firstOrNull()?.let { it.displayName.ifBlank { it.id } } ?: "选择模型"

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable { expanded = true }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).widthIn(max = 240.dp))
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }

    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, modifier = Modifier.width(340.dp)) {
        PopupCard {
            BasicTextField(search, { search = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                textStyle = TextStyle(color = palette.textSecondary, fontSize = DeskType.detail),
                decorationBox = { field ->
                    Box {
                        if (search.isEmpty()) Text("搜索模型或服务商…", color = palette.textMuted, fontSize = DeskType.detail)
                        field()
                    }
                })
            val groups = if (grouped) providers.filter { it.available && !it.pending && it.models.isNotEmpty() } else emptyList()
            val entries = groups.ifEmpty { listOf(null) }
            var count = 0
            if (setupHint != null) PopupHeading(setupHint) else {
                entries.forEach { provider ->
                    val heading = provider?.name ?: thread.backend.label
                    val items = VisualPolicy.modelOptions(provider, caps?.models.orEmpty()).filter {
                        listOf(heading, it.label, it.id).any { value -> value.contains(search.trim(), true) }
                    }
                    if (items.isNotEmpty()) PopupHeading(heading)
                    items.forEach { item ->
                        count++
                        val id = NativeModelRouting.sessionModelId(thread.backend, item.id, provider?.models.orEmpty().map { it.id.trim() })
                        PopupOption(item.label, null, (provider == null || provider.id == activeRecord?.id) &&
                            (item.id == modelId || item.id == caps?.model)) {
                            expanded = false
                            if (provider != null && provider.id != activeRecord?.id) confirm = provider to id
                            else graph.agent.setModel(thread.id, id, graph.shell::showToast)
                        }
                    }
                }
                if (count == 0) {
                    if (caps == null) PopupOption("重新加载可用模型", null, false) {
                        graph.agent.loadModels(thread.id, graph.shell::showToast)
                    } else PopupHeading("没有匹配的模型")
                }
            }
        }
    }
    confirm?.let { (provider, model) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("切换到 " + provider.name + "？") },
            text = { Text("将更改 " + thread.backend.label + " 的服务商绑定。已有消息时会新建对话，原对话保留。") },
            confirmButton = { TextButton(onClick = {
                confirm = null
                val draft = ChatDraftMemory.get(thread.id)
                graph.agent.switchProvider(thread, provider.id, model, { ChatDraftMemory.put(it, draft) }, graph.shell::showToast)
            }) { Text("切换") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}
