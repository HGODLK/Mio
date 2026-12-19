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
    val providers by graph.providers.providers.collectAsState()
    var search by remember(expanded) { mutableStateOf("") }
    var confirm by remember(thread.id) { mutableStateOf<Pair<ProviderRecord,String>?>(null) }
    val grouped = thread.backend == AgentBackend.DSH || (activeRecord != null &&
        thread.backend in setOf(AgentBackend.CODEX, AgentBackend.CLAUDE_CODE))
    var page by remember(expanded) { mutableIntStateOf(0) }
    val raw = ModelLabels.extractModelId(caps?.model.orEmpty())
    val modelId = if (thread.backend == AgentBackend.CLAUDE_CODE && activeRecord != null)
        NativeModelRouting.claudeSlotMap(activeRecord.models.map { it.id })[raw] ?: raw else raw
    val label = modelId.ifBlank { activeRecord?.models?.firstOrNull()?.id ?: "选择模型" }
    val effort = caps?.effort?.let(::effortTitle)
    val summary = listOfNotNull(label, effort).joinToString("  ")

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable { expanded = true }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(summary, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).widthIn(max = 240.dp))
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }

    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, modifier = Modifier.width(340.dp)) {
        PopupCard {
            if (page == 0) {
                ChoiceRow("模型",label) { page = 1 }
                if (!caps?.efforts.isNullOrEmpty()) ChoiceRow("推理等级",effort ?: "平台默认") { page = 2 }
            } else if (page == 2) {
                ChoiceRow("‹  推理等级","") { page = 0 }
                caps?.efforts.orEmpty().distinctBy { it.id }.forEach { option ->
                    PopupOption(effortTitle(option.id),option.description,option.id == caps?.effort) {
                        graph.agent.setEffort(thread.id, option.id, graph.shell::showToast)
                        expanded = false
                    }
                }
            } else {
                ChoiceRow("‹  模型","") { page = 0 }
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
                        if (thread.isDraft && !grouped) PopupHeading("首次发送后显示账号可用模型")
                        else if (caps == null) PopupOption("重新加载可用模型", null, false) {
                            graph.agent.loadModels(thread.id, graph.shell::showToast)
                        } else PopupHeading("没有匹配的模型")
                    }
                }
            }
        }
    }
    confirm?.let { (provider, model) ->
        com.deskone.ui.components.GlassPrompt(onDismissRequest = { confirm = null }, title = { Text("切换到 " + provider.name + "？") },
            text = { Text("将更改 " + thread.backend.label + " 的服务商绑定。已有消息时会新建对话，原对话保留。") },
            confirmButton = { TextButton(onClick = {
                confirm = null
                val draft = ChatDraftMemory.get(thread.id)
                graph.agent.switchProvider(thread, provider.id, model, { ChatDraftMemory.put(it, draft) }, graph.shell::showToast)
            }) { Text("切换") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}

@Composable
private fun ChoiceRow(title: String, value: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick=onClick)
        .padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = palette.textPrimary, fontSize = DeskType.detail)
        Spacer(Modifier.width(16.dp))
        Text(value, Modifier.weight(1f), color = palette.textMuted, fontSize = DeskType.detail,
            textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (value.isNotBlank()) Text("  ›", color = palette.textMuted)
    }
}
