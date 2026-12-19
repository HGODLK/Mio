package com.deskone.ui.browser

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.BrowserTab
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskIconButton
import kotlinx.coroutines.launch

/** 记录已出现过的标签：首次组合时已有标签不播入场，之后新建/重开的标签才播放。 */
private class TabEntranceMemory {
    private var primed = false
    private val known = HashSet<String>()

    fun animate(id: String): Boolean {
        if (!primed) {
            known += id
            return false
        }
        return id !in known.also { it.add(id) }
    }

    fun prime() { primed = true }
}

/**
 * 浏览器标签行：
 * - 新建标签淡入并轻微缩放到位；
 * - 关闭标签先在原位收缩淡出约 140ms，再真正移除，点击其它标签不受影响；
 * - 切换标签时选中底色与文字色平滑过渡，按压缩放来自 graphicsLayer，不推动布局。
 */
@Composable
internal fun BrowserTabsRow(
    graph: AppGraph,
    tabs: List<BrowserTab>,
    activeTabId: String,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val palette = LocalDeskPalette.current
    val entrance = remember { TabEntranceMemory() }
    // 首次组合后立即标记，之后新增的标签才播入场动画。
    LaunchedEffect(entrance) { entrance.prime() }
    val exit = remember { Animatable(1f) }
    var closingId by remember { mutableStateOf<String?>(null) }

    val closeTab: (String) -> Unit = { id ->
        if (closingId == null) {
            closingId = id
            scope.launch {
                try {
                    exit.animateTo(0f, deskTween(140))
                    graph.browser.closeTab(id)
                } finally {
                    closingId = null
                    exit.snapTo(1f)
                }
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(palette.low)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEach { tab ->
            val animate = remember(tab.id) { entrance.animate(tab.id) }
            BrowserTabItem(
                title = tab.title.ifBlank { "新标签页" },
                selected = tab.id == activeTabId,
                closing = tab.id == closingId,
                entrance = animate,
                exitProgress = { if (tab.id == closingId) exit.value else 1f },
                onSelect = { graph.browser.selectTab(tab.id) },
                onClose = { closeTab(tab.id) },
            )
        }
        DeskIconButton(
            icon = Icons.Rounded.Add,
            contentDescription = "新建标签页",
            onClick = { graph.browser.newTab() },
            size = 26.dp,
            iconSize = 15.dp,
        )
    }
}

@Composable
private fun BrowserTabItem(
    title: String,
    selected: Boolean,
    closing: Boolean,
    entrance: Boolean,
    exitProgress: () -> Float,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !closing) 0.97f else 1f,
        animationSpec = deskTween(if (pressed) 70 else 150),
        label = "标签按压",
    )
    val background by animateColorAsState(
        targetValue = if (selected) palette.high else Color.Transparent,
        animationSpec = deskTween(160),
        label = "标签选中底色",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) palette.textPrimary else palette.textMuted,
        animationSpec = deskTween(160),
        label = "标签文字色",
    )
    val enter = remember { Animatable(if (entrance) 0f else 1f) }
    LaunchedEffect(enter) {
        if (enter.value < 1f) {
            // 先按初始态完成一帧布局，再起步，避免首帧闪出成品。
            withFrameNanos { }
            enter.animateTo(1f, deskTween(210))
        }
    }
    Row(
        modifier = Modifier
            .height(27.dp)
            .graphicsLayer {
                val e = enter.value.coerceIn(0f, 1f)
                val x = exitProgress().coerceIn(0f, 1f)
                val s = pressScale * (0.9f + 0.1f * e) * (0.94f + 0.06f * x)
                alpha = e * x
                scaleX = s
                scaleY = s
            }
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = !closing,
                onClick = onSelect,
            )
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = textColor,
            fontSize = DeskType.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(104.dp),
        )
        DeskIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "关闭标签",
            onClick = onClose,
            enabled = !closing,
            size = 22.dp,
            iconSize = 12.dp,
        )
    }
}