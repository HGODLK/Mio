package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.state.SubagentItem
import com.deskone.state.SubagentTone
import com.deskone.state.SubagentTreeRow
import com.deskone.state.ThreadSubagentState
import com.deskone.state.orderSubagentsAsTree
import com.deskone.state.subagentStatusLabel
import com.deskone.state.subagentTone
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.WindowGlass

/**
 * 聊天顶栏的子代理导航：
 * - 主代理名弱化显示，查看子代理时可点击返回主对话；
 * - 有子代理时右侧显示“当前子代理名”下拉触发器（未选中时显示子代理数量），
 *   浮层里每行有状态点、任务名、标识、Token、时间，点击即切换；没有子代理时只显示主代理名。
 */
@Composable
internal fun SubagentTopBar(
    graph: AppGraph,
    thread: ChatThread,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val states by graph.agent.subagents.states.collectAsState()
    val capsByThread by graph.agent.threadCapabilities.collectAsState()
    val state = states[thread.id]
    val items = state?.items.orEmpty()
    val selected = state?.selectedItem
    var expanded by remember(thread.id) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val mainName = thread.title.ifBlank { thread.backend.takeIf { it != AgentBackend.NONE }?.label ?: "主代理" }
    val viewingSubagent = selected != null
    val tree = remember(items) { orderSubagentsAsTree(items) }
    val stopSupported = capsByThread[thread.id]?.subagents == true

    LaunchedEffect(items.isEmpty()) {
        if (items.isEmpty()) expanded = false
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = mainName,
            color = if (viewingSubagent) palette.textMuted else palette.textPrimary,
            fontSize = if (viewingSubagent) DeskType.detail else DeskType.body,
            fontWeight = if (viewingSubagent) FontWeight.Normal else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(8.dp))
                .then(if (viewingSubagent) Modifier.clickable { graph.agent.selectSubagent(thread.id, null) } else Modifier)
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )
        if (items.isNotEmpty()) {
            Text("/", color = palette.strong, fontSize = DeskType.caption)
            Box(Modifier.weight(1.2f, fill = false).onGloballyPositioned { anchor = it.boundsInWindow() }) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expanded = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val triggerTone = when {
                        selected != null -> subagentTone(selected)
                        items.any { it.hasPendingAuthorization } -> SubagentTone.APPROVAL
                        items.any { it.running } -> SubagentTone.BUSY
                        else -> SubagentTone.MUTED
                    }
                    SubagentStatusDot(triggerTone, size = 7.dp)
                    Text(
                        text = selected?.displayName ?: "子代理 ${items.size}",
                        color = palette.textSecondary,
                        fontSize = DeskType.caption,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        Icons.Rounded.ArrowDropDown,
                        contentDescription = "切换子代理",
                        tint = palette.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor) {
                WindowGlass(shape = RoundedCornerShape(18.dp)) {
                    SubagentDropdown(
                        graph = graph,
                        threadId = thread.id,
                        state = state,
                        tree = tree,
                        stopSupported = stopSupported,
                        compact = compact,
                        onDismiss = { expanded = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun SubagentDropdown(
    graph: AppGraph,
    threadId: String,
    state: ThreadSubagentState?,
    tree: List<SubagentTreeRow>,
    stopSupported: Boolean,
    compact: Boolean,
    onDismiss: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val running = state?.items.orEmpty().count { it.running }
    Column(
        modifier = Modifier.widthIn(min = 264.dp, max = if (compact) 320.dp else 384.dp).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "子代理",
                color = palette.textPrimary,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (running > 0 && stopSupported) {
                Text(
                    text = "停止全部",
                    color = palette.danger,
                    fontSize = DeskType.caption,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { graph.agent.stopAllSubagents(threadId) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        if (tree.isEmpty()) {
            Text("暂无子代理", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(8.dp))
        }
        tree.forEach { row ->
            key(row.item.agentId) {
                SubagentDropdownRow(
                    item = row.item,
                    indent = row.indent,
                    selected = state?.selectedAgentId == row.item.agentId,
                    onClick = {
                        graph.agent.selectSubagent(threadId, row.item.agentId)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun SubagentDropdownRow(
    item: SubagentItem,
    indent: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val tone = subagentTone(item)
    val duration = rememberSubagentDuration(item)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.selected else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 8.dp + (indent * 14).dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            SubagentStatusDot(tone, size = 7.dp)
            Text(
                text = item.displayName,
                color = palette.textPrimary,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(subagentStatusLabel(item), color = subagentToneColor(tone, palette), fontSize = DeskType.caption, maxLines = 1)
            if (selected) {
                Text("当前", color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "标识 ${item.agentId}",
                color = palette.textMuted,
                fontSize = DeskType.caption,
                fontFamily = MonoFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(subagentFactsText(item, duration), color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1)
        }
    }
}