package com.mio.ui.task

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.task.RunState
import com.mio.theme.DeskPalette
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter

internal fun RunState.color(palette: DeskPalette): Color = when (this) {
    RunState.RUNNING, RunState.CHECKING, RunState.QUEUED -> palette.accent
    RunState.CONFIRM, RunState.BLOCKED, RunState.UNKNOWN -> palette.approval
    RunState.FAILED, RunState.TIMEOUT -> palette.danger
    RunState.PASSED -> palette.cdp
    RunState.FINISHED, RunState.STOPPED, RunState.SKIPPED -> palette.textMuted
}

@Composable
internal fun RunBadge(state: RunState) {
    val tint by animateColorAsState(state.color(LocalDeskPalette.current), deskTween(160), label = "运行状态")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (state == RunState.RUNNING || state == RunState.CHECKING)
            CircularProgressIndicator(Modifier.size(12.dp), color = tint, strokeWidth = 1.5.dp)
        Text(state.label, color = tint, fontSize = DeskType.caption, maxLines = 1)
    }
}

@Composable
internal fun TaskAction(label: String, color: Color = LocalDeskPalette.current.accent, enabled: Boolean = true, onClick: () -> Unit) {
    Text(label, color = if (enabled) color else LocalDeskPalette.current.textMuted, fontSize = DeskType.detail, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable(enabled, onClick = onClick)
            .heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 8.dp))
}

/** 点按后弹出单选列表的紧凑选择器。 */
@Composable
internal fun <T> TaskPick(label: String, options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, enabled: Boolean = true, onPick: (T) -> Unit) {
    val palette = LocalDeskPalette.current
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val current = options.find { it.first == selected }?.second
    Box(modifier) {
        Row(Modifier.then(BoundsReporter { anchor = it }).clip(RoundedCornerShape(9.dp)).background(palette.high)
            .clickable(enabled) { open = true }.heightIn(min = 34.dp).padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (label.isEmpty()) current.orEmpty() else "$label：${current ?: "请选择"}",
                color = if (enabled) palette.textPrimary else palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AnchoredPopup(open, { open = false }, anchor, Modifier.width(230.dp), alignEnd = false) {
            PopupCard { options.forEach { (value, name) -> PopupOption(name, null, value == selected) { open = false; onPick(value) } } }
        }
    }
}
