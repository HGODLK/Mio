package com.mio.ui.code

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.theme.LocalDeskPalette

internal class ExplorerSplit {
    var visible by mutableStateOf(true)
    var width by mutableFloatStateOf(204f)
}

@Composable
internal fun ExplorerSplitPane(
    split: ExplorerSplit, modifier: Modifier, tree: @Composable () -> Unit,
    editor: @Composable RowScope.() -> Unit,
) {
    val density = LocalDensity.current.density
    val palette = LocalDeskPalette.current
    var dragging by remember { mutableStateOf(false) }
    var raw by remember { mutableFloatStateOf(split.width) }
    BoxWithConstraints(modifier) {
        val maximum = (maxWidth.value - 108f).coerceAtLeast(0f)
        val minimum = minOf(176f, maximum)
        val target = split.width.coerceIn(minimum, maximum)
        val width by animateDpAsState(if (split.visible) target.dp else 0.dp,
            if (dragging) snap() else deskTween(240), label = "文件树宽度")
        Row(Modifier.fillMaxSize()) {
            // 收起只裁切视口，保留目录、滚动位置和选中行。
            Box(Modifier.width(width).fillMaxHeight().clipToBounds()) {
                Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(target.dp)) { tree() }
            }
            editor()
        }
        if (split.visible && width.value > 0f) {
            Box(Modifier.offset(x = width - 10.dp).width(20.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxHeight().width(1.dp).background(palette.subtle))
                Box(Modifier.size(20.dp, 64.dp)
                    .pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW))
                    .draggable(rememberDraggableState { delta ->
                        raw = (raw + delta / density).coerceAtMost(maximum)
                        split.width = raw.coerceAtLeast(minimum)
                    }, Orientation.Horizontal, onDragStarted = {
                        raw = width.value
                        dragging = true
                    }, onDragStopped = {
                        dragging = false
                        if (raw < minimum - 32f) split.visible = false
                    }), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(4.dp, 36.dp).background(if (dragging) palette.accent else palette.textMuted.copy(alpha = .4f), CircleShape))
                }
            }
        }
    }
}
