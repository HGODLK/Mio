package com.deskone.ui.chat

import androidx.compose.runtime.setValue

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import com.deskone.ui.components.SpringReveal
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun ProcessReveal(expanded: Boolean, animateEntry: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var entered by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(!animateEntry) }
    androidx.compose.runtime.LaunchedEffect(Unit) { entered = true }
    SpringReveal(expanded && entered) { Column(content = content) }
}

/**
 * 当前一轮思考过程与工具调用的总开关：点击可一键收起或展开本轮全部过程内容。
 */
@Composable
internal fun TurnProcessToggleRow(
    reasoningCount: Int,
    toolCount: Int,
    running: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, deskTween(180), label = "过程总开关箭头")
    val summary = buildProcessSummary(reasoningCount, toolCount, running)
    Row(
        modifier = modifier
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.low.copy(alpha = 0.72f))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (running) {
            CircularProgressIndicator(
                color = palette.accent,
                strokeWidth = 1.5.dp,
                modifier = Modifier.size(13.dp),
            )
        } else {
            Icon(
                Icons.Rounded.Layers,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = summary,
            color = if (running) palette.textPrimary else palette.textSecondary,
            fontSize = DeskType.caption,
        )
        Spacer(Modifier.width(2.dp))
        Text(
            text = if (expanded) "收起" else "展开",
            color = palette.textMuted,
            fontSize = DeskType.caption,
        )
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "收起本轮思考与工具" else "展开本轮思考与工具",
            tint = palette.textMuted,
            modifier = Modifier
                .size(15.dp)
                .graphicsLayer { rotationZ = rotation },
        )
    }
}

internal fun buildProcessSummary(reasoningCount: Int, toolCount: Int, running: Boolean): String = when {
    running && reasoningCount > 0 && toolCount > 0 -> "正在思考 · 已调用 $toolCount 个工具"
    running && toolCount > 0 -> "正在执行工具（$toolCount）"
    running -> "正在思考"
    reasoningCount > 0 && toolCount > 0 -> "思考与 $toolCount 次工具调用"
    toolCount > 0 -> "调用了 $toolCount 个工具"
    reasoningCount > 1 -> "思考过程（$reasoningCount 段）"
    else -> "思考过程"
}
