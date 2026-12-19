package com.deskone.ui.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.motion.deskTween
import com.deskone.state.ProviderCatalog
import com.deskone.state.ProviderRecord
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskIconButton

/**
 * “模型服务”分类主页：始终展示全部服务商列表。
 * 新增/编辑进入同分类的内嵌二级页（由 SettingsDialog 路由与页面动画承载），不叠弹窗。
 */
@Composable
internal fun ProviderSettingsPage(
    graph: AppGraph,
    scrollState: ScrollState,
    onAdd: () -> Unit,
    onEdit: (ProviderRecord) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val providers by graph.providers.providers.collectAsState()
    val notice by graph.providers.notice.collectAsState()
    val context = LocalContext.current
    val orderStore = remember(context) { ProviderOrderStore(context) }
    var displayOrder by remember { mutableStateOf(orderStore.load()) }
    // 主机返回顺序优先，再按本机展示顺序偏好排；未知的新服务商排在已知项之后。
    val orderedProviders = remember(providers, displayOrder) {
        if (displayOrder.isEmpty()) providers else {
            val ranks = displayOrder.withIndex().associate { it.value to it.index }
            providers.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }
        }
    }
    fun moveProvider(id: String, delta: Int) {
        val ids = orderedProviders.map { it.id }.toMutableList()
        val index = ids.indexOf(id)
        val target = index + delta
        if (index < 0 || target !in ids.indices) return
        val moved = ids.removeAt(index)
        ids.add(target, moved)
        displayOrder = ids
        orderStore.save(ids)
    }
    SettingsPage(scrollState) {
        Row(
            modifier = Modifier.fillMaxWidth().searchTarget("providers"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "模型服务商",
                    color = palette.textPrimary,
                    fontSize = SettingsType.cardTitle,
                    lineHeight = SettingsType.cardTitleLine,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (providers.isEmpty()) "添加服务商后即可在 Agent 中使用这些模型。"
                    else "共 ${providers.size} 个服务商，密钥只加密保存且不回填明文。",
                    color = palette.textSecondary,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                )
            }
            SettingsChoice("添加服务商", true, onAdd, Modifier.searchTarget("provider-add"))
        }
        if (providers.isEmpty()) {
            SettingsCard {
                SettingsCardBody {
                    SettingsDescription("还没有服务商，点“添加服务商”创建。")
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().animateContentSize(deskTween(220)),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            orderedProviders.forEachIndexed { index, record ->
                ProviderCard(
                    record = record,
                    canMoveUp = index > 0,
                    canMoveDown = index < orderedProviders.lastIndex,
                    onMoveUp = { moveProvider(record.id, -1) },
                    onMoveDown = { moveProvider(record.id, 1) },
                    onEdit = { onEdit(record) },
                    onDelete = { graph.providers.delete(record) },
                )
            }
        }
        notice?.takeIf { it.isNotBlank() }?.let { text ->
            Text(
                text = text,
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun ProviderCard(
    record: ProviderRecord,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    SettingsCard {
        SettingsCardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (record.available && !record.pending) palette.cdp else palette.textMuted.copy(alpha = 0.45f)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = record.name,
                    color = palette.textPrimary,
                    fontSize = SettingsType.cardTitle,
                    lineHeight = SettingsType.cardTitleLine,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (record.pending) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "已暂存",
                        color = palette.approval,
                        fontSize = SettingsType.secondary,
                        lineHeight = SettingsType.secondaryLine,
                    )
                }
            }
            Text(
                text = "${record.protocol.label} · ${record.baseUrl}",
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                fontFamily = MonoFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val keyLabel = if (record.hasKey) "密钥 ••••••••${record.keyTail.orEmpty()}" else "未设置密钥"
            val bindingLabel = if (record.bindings.isEmpty()) "未绑定" else "绑定 " + record.bindings.joinToString(" / ") { wire ->
                ProviderCatalog.bindableTargets.firstOrNull { it.first == wire }?.second ?: wire
            }
            Text(
                text = "$keyLabel · ${record.models.size} 个模型 · $bindingLabel",
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.size(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DeskIconButton(
                    icon = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "上移 ${record.name}",
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    size = 30.dp,
                    iconSize = 17.dp,
                )
                DeskIconButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "下移 ${record.name}",
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    size = 30.dp,
                    iconSize = 17.dp,
                )
                SettingsChoice("编辑", false, onEdit)
                SettingsChoice("删除", false, onDelete)
            }
        }
    }
}