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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.deskone.state.ProviderDraft
import com.deskone.state.ProviderRecord
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/**
 * 服务商管理：永远先展示“全部服务商”列表，点“编辑”才进入编辑二级页。
 * 二级导航只存在于本次进入期间；进入/离开时都会清掉草稿记录，下次重新进入不会自动跳进编辑页。
 */
@Composable
internal fun ProviderSettingsSection(graph: AppGraph) {
    // 导航只由本次进入后的点击决定：初始目标固定为 null（全部服务商列表），不读取上次编辑残留。
    var target by remember { mutableStateOf<ProviderEditorTarget?>(ProviderEditorMemory.initialTarget()) }
    DisposableEffect(Unit) {
        // 进入时清掉上一次可能残留的草稿，保证列表先行、编辑表单不串入旧值。
        ProviderEditorMemory.clearNavigation()
        onDispose {
            // 关闭设置、顶栏返回模型总览或切到其它主分类时同样清理；下次进入仍从列表开始。
            ProviderEditorMemory.clearNavigation()
        }
    }
    com.deskone.motion.DeskPage(target, { if (it == null) 0 else 1 }) { current ->
        when (current) {
            null -> ProviderList(
                graph = graph,
                onAdd = { target = ProviderEditorTarget.New },
                onEdit = { target = ProviderEditorTarget.Edit(it.id) },
            )
            ProviderEditorTarget.New -> {
                val initial = remember { ProviderDraft() }
                ProviderEditor(graph, initial = initial, onBack = {
                    ProviderEditorMemory.clear(initial)
                    target = null
                })
            }
            is ProviderEditorTarget.Edit -> {
                val draft = graph.providers.draftFor(current.id)
                if (draft != null) {
                    ProviderEditor(graph, initial = draft, onBack = {
                        ProviderEditorMemory.clear(draft)
                        target = null
                    })
                } else {
                    // 服务商在编辑期间被删除或列表尚未同步：退回列表，避免停在空白二级页。
                    LaunchedEffect(current.id) { target = null }
                }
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
                Text("全部服务商", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                if (providers.isNotEmpty()) {
                    Text("共 ${providers.size} 个，点“编辑”进入详情", color = palette.textMuted, fontSize = DeskType.caption)
                }
            }
            SettingsChoice("添加服务商", true, onAdd)
        }
        if (providers.isEmpty()) {
            SettingsCard {
                SettingsCardBody {
                    Text("还没有服务商，点“添加服务商”创建。", color = palette.textMuted, fontSize = DeskType.detail, lineHeight = 21.sp)
                }
            }
        }
        // 列表始终展示全部服务商（含显示名、协议、Base URL、密钥尾号、模型数、绑定与编辑/删除）。
        providers.forEach { record ->
            SettingsCard {
                SettingsCardBody {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(if (record.available && !record.pending) palette.cdp else palette.textMuted.copy(alpha = 0.45f)))
                                Spacer(Modifier.width(8.dp))
                                Text(record.name, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (record.pending) {
                                    Spacer(Modifier.width(8.dp))
                                    Text("已暂存", color = palette.approval, fontSize = DeskType.caption)
                                }
                            }
                            Text("${record.protocol.label} · ${record.baseUrl}", color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val keyLabel = if (record.hasKey) "密钥 ••••••••${record.keyTail.orEmpty()}" else "未设置密钥"
                            val bindingLabel = if (record.bindings.isEmpty()) "未绑定" else "绑定 " + record.bindings.joinToString(" / ") { wire -> ProviderCatalog.bindableTargets.firstOrNull { it.first == wire }?.second ?: wire }
                            Text("$keyLabel · ${record.models.size} 个模型 · $bindingLabel", color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        SettingsChoice("编辑", false, { onEdit(record) })
                        SettingsChoice("删除", false, { graph.providers.delete(record) })
                    }
                }
            }
        }
        notice?.let { Text(it, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) }
        Spacer(Modifier.height(12.dp))
    }
}
