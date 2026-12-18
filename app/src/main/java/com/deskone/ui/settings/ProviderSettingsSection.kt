package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.state.ProviderCatalog
import com.deskone.state.ProviderRecord
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

private sealed interface ProviderEditorTarget {
    data object New : ProviderEditorTarget
    data class Edit(val id: String) : ProviderEditorTarget
}

/** 服务商列表与编辑页的轻量导航；状态不塞进 SettingsDialog。 */
@Composable
internal fun ProviderSettingsSection(graph: AppGraph) {
    fun restoredTarget(): ProviderEditorTarget? = when (val key = ProviderEditorMemory.restoreTarget()) {
        null -> null
        else -> if (key.startsWith("new:")) ProviderEditorTarget.New else ProviderEditorTarget.Edit(key)
    }
    var target by remember { mutableStateOf(restoredTarget()) }
    com.deskone.motion.DeskPage(target, { if (it == null) 0 else 1 }) { current ->
        when (current) {
            null -> ProviderList(graph, onAdd = { target = ProviderEditorTarget.New }, onEdit = { target = ProviderEditorTarget.Edit(it.id) })
            ProviderEditorTarget.New -> {
                val initial = com.deskone.state.ProviderDraft()
                ProviderEditor(graph, initial = initial, onBack = { ProviderEditorMemory.clear(initial); target = null })
            }
            is ProviderEditorTarget.Edit -> {
                val draft = graph.providers.draftFor(current.id)
                if (draft != null) ProviderEditor(graph, initial = draft, onBack = { ProviderEditorMemory.clear(draft); target = null })
            }
        }
    }
}

@Composable
private fun ProviderList(graph: AppGraph, onAdd: () -> Unit, onEdit: (ProviderRecord) -> Unit) {
    val palette = LocalDeskPalette.current
    val providers by graph.providers.providers.collectAsState()
    val notice by graph.providers.notice.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("服务商", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                Text("Claude Code、Codex、DSH 可共用这里的 API 密钥；Antigravity（agy）只支持账号登录。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            SettingsChoice("添加服务商", true, onAdd)
        }
        if (providers.isEmpty()) {
            SettingsCard {
                SettingsCardBody {
                    Text("还没有服务商。点“添加服务商”选择模板或直接填写，运行时没起来时密钥会先在本机加密暂存。", color = palette.textMuted, fontSize = DeskType.detail, lineHeight = 21.sp)
                }
            }
        }
        providers.forEach { record ->
            SettingsCard {
                SettingsCardBody {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(if (record.available && !record.pending) palette.cdp else palette.textMuted.copy(alpha = 0.45f)))
                        Spacer(Modifier.width(9.dp))
                        Text(record.name, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        Text("自定义", color = palette.textMuted, fontSize = DeskType.micro, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(palette.high).padding(horizontal = 6.dp, vertical = 2.dp))
                        Spacer(Modifier.weight(1f))
                        if (record.pending) Text("已暂存", color = palette.approval, fontSize = DeskType.caption)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("${record.protocol.label} · ${record.baseUrl}", color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val detail = buildList {
                        add(if (record.hasKey) "密钥 ••••••••${record.keyTail.orEmpty()}" else "未设置密钥")
                        add("${record.models.size} 个模型")
                        if (record.bindings.isNotEmpty()) add("绑定 " + record.bindings.joinToString(" / ") { wire -> ProviderCatalog.bindableTargets.firstOrNull { it.first == wire }?.second ?: wire })
                    }.joinToString(" · ")
                    Text(detail, color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
                    if (record.pending) Text("已暂存，运行时启动后会自动保存", color = palette.approval, fontSize = DeskType.caption)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SettingsChoice("编辑", false, { onEdit(record) }, Modifier.weight(1f))
                        SettingsChoice("删除", false, { graph.providers.delete(record) }, Modifier.weight(1f))
                    }
                }
            }
        }
        notice?.let { Text(it, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) }
        Spacer(Modifier.height(12.dp))
    }
}
