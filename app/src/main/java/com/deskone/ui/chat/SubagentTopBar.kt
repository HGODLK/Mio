package com.deskone.ui.chat

import androidx.compose.animation.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import com.deskone.motion.DeskEase
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.deskone.motion.deskTween
import com.deskone.state.formatSubagentTokens
import com.deskone.state.formatSubagentDuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.WindowGlass

/**
 * 聊天顶栏的子代理导航：
 * - 主代理名弱化显示，查看子代理时可点击返回主对话；
 * - 有子代理时右侧显示“当前子代理名”下拉触发器（未选中时显示子代理数量），
 *   浮层里每行有状态点、任务名、类型、Token、时间，点击即切换；没有子代理时只显示主代理名。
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
    val rotation = animateFloatAsState(if (expanded) 180f else 0f, deskTween(260), label = "展开子代理")
    val pending = state?.pendingAuthorizationCount ?: 0
    val running = state?.runningCount ?: 0
    val stopSupported = capsByThread[thread.id]?.subagents == true

    LaunchedEffect(items.isEmpty()) {
        if (items.isEmpty()) expanded = false
    }

    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val childWidth = remember(measurer, density, selected?.displayName, pending, running) {
            val measured = measurer.measure(
                selected?.displayName.orEmpty(),
                style = androidx.compose.ui.text.TextStyle(fontFamily = com.deskone.theme.SarasaUi, fontSize = DeskType.reading, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
            with(density) { measured.size.width.toDp() } + if (pending > 0 || running > 0) 126.dp else 68.dp
        }
        val mainLimit = maxOf(maxWidth * 0.42f, maxWidth - childWidth)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (viewingSubagent) {
                Text(
                    mainName, color = palette.textSecondary, fontSize = DeskType.body,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = mainLimit).clip(RoundedCornerShape(8.dp))
                        .clickable { graph.agent.selectSubagent(thread.id, null) }
                        .padding(horizontal = 4.dp, vertical = 9.dp),
                )
                Text("/", color = palette.textMuted, fontSize = DeskType.body)
            }
            Box(Modifier.weight(1f, fill = false).onGloballyPositioned { anchor = it.boundsInWindow() }) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .then(if (items.isNotEmpty()) Modifier.clickable { expanded = true } else Modifier)
                        .defaultMinSize(minHeight = 38.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AnimatedContent(
                        targetState = selected?.displayName ?: mainName,
                        transitionSpec = {
                            fadeIn(deskTween(210)).togetherWith(fadeOut(deskTween(160)))
                                .using(SizeTransform { _, _ -> deskTween(240) })
                        },
                        modifier = Modifier.weight(1f, fill = false), label = "当前代理",
                    ) { name ->
                        Text(name, color = palette.textPrimary, fontSize = DeskType.reading,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (pending > 0 || running > 0) {
                        SubagentStatusDot(if (pending > 0) SubagentTone.APPROVAL else SubagentTone.BUSY, size = 6.dp)
                        Text(if (pending > 0) "待处理 $pending" else "$running", color = palette.textSecondary, fontSize = DeskType.caption)
                    }
                    if (items.isNotEmpty()) Icon(
                        Icons.Rounded.ArrowDropDown,
                        contentDescription = "切换子代理",
                        tint = palette.textMuted,
                        modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = rotation.value },
                    )
                }
            }
        }
        if (items.isNotEmpty()) {
            AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, alignEnd = false) {
                WindowGlass(shape = RoundedCornerShape(18.dp)) {
                    SubagentDropdown(
                        graph = graph,
                        threadId = thread.id,
                        state = state,
                        tree = remember(items) { orderSubagentsAsTree(items) },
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
    val running = state?.runningCount ?: 0
    val window = LocalWindowInfo.current.containerSize
    val maxHeight = with(LocalDensity.current) { window.height.toDp() * 0.72f }
    val width = with(LocalDensity.current) { (window.width.toDp() - 24.dp).coerceIn(0.dp, if (compact) 320.dp else 360.dp) }
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(entrance) { entrance.animateTo(1f, tween(420, easing = LinearEasing)) }
    LazyColumn(Modifier.width(width).heightIn(max = maxHeight).padding(6.dp)) {
        if (running > 1 && stopSupported) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$running 个运行中", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.weight(1f))
                    Text("全部停止", color = palette.danger, fontSize = DeskType.detail,
                        modifier = Modifier.clickable { graph.agent.stopAllSubagents(threadId) }.padding(8.dp))
                }
            }
        }
        state?.notice?.let { notice ->
            item { Text(notice, color = palette.danger, fontSize = DeskType.caption, modifier = Modifier.padding(8.dp)) }
        }
        itemsIndexed(tree, key = { _, row -> row.item.agentId }) { index, row ->
            val item = row.item
            val stopping = item.agentId in state?.stopping.orEmpty()
            SubagentDropdownRow(
                item = item,
                indent = row.indent,
                selected = state?.selectedAgentId == item.agentId,
                stopping = stopping,
                onStop = if (item.running && stopSupported) {
                    { graph.agent.stopSubagent(threadId, item.agentId) }
                } else null,
                onClick = {
                    graph.agent.selectSubagent(threadId, item.agentId)
                    onDismiss()
                },
                modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = deskTween(280)).graphicsLayer {
                    val delay = index.coerceAtMost(7) * 0.055f
                    val p = DeskEase.transform(((entrance.value - delay) / 0.615f).coerceIn(0f, 1f))
                    alpha = p
                    translationY = -14.dp.toPx() * (1f - p)
                },
            )
        }
    }
}

@Composable
private fun SubagentDropdownRow(
    item: SubagentItem,
    indent: Int,
    selected: Boolean,
    stopping: Boolean,
    onStop: (() -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val palette = LocalDeskPalette.current
    val tone = subagentTone(item)
    val duration = rememberSubagentDuration(item)
    val tokens = formatSubagentTokens(item.tokens)
    val status = subagentStatusLabel(item)
    val subtitle = item.kind?.trim()?.takeIf { it.isNotEmpty() && it != item.displayName && it != item.agentId }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.selected else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp + (indent.coerceAtMost(3) * 10).dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SubagentStatusDot(tone, size = 6.dp)
        Column(Modifier.weight(1f)) {
            Text(item.displayName, color = palette.textPrimary, fontSize = DeskType.body,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val showStatus = item.hasPendingAuthorization || tone == SubagentTone.DANGER || subtitle == null
            Text(if (showStatus) status else subtitle.orEmpty(),
                color = if (item.hasPendingAuthorization || tone == SubagentTone.DANGER) subagentToneColor(tone, palette) else palette.textMuted,
                fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            if (tokens != null) Text("$tokens tok", color = palette.textMuted, fontSize = DeskType.caption)
            if (duration > 0L) Text(formatSubagentDuration(duration), color = palette.textMuted, fontSize = DeskType.caption)
        }
        if (onStop != null) {
            Text(if (stopping) "停止中" else "停止", color = palette.danger, fontSize = DeskType.caption,
                modifier = Modifier.clickable(enabled = !stopping, onClick = onStop).padding(6.dp))
        } else {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = status, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }
}
