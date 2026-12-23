package com.mio.ui.workbench

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mio.motion.deskTween
import com.mio.state.PaneBox
import com.mio.state.WorkbenchTab
import com.mio.state.visibleFloat
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskGlassDefaults

internal val PaneBoxConverter = TwoWayConverter<PaneBox, AnimationVector4D>(
    { AnimationVector4D(it.left, it.top, it.width, it.height) },
    { PaneBox(it.v1, it.v2, it.v3, it.v4) },
)

/** 停靠窗口被拖离网格：缩到便于移动的大小，标题仍在指针下方。 */
internal fun undocked(tab: WorkbenchTab, box: PaneBox, pointerX: Float, width: Float, height: Float): PaneBox {
    val w = box.width.coerceAtMost(width * .5f)
    val h = box.height.coerceAtMost(height * .62f)
    val anchor = if (box.width > 0f) ((pointerX - box.left) / box.width).coerceIn(0f, 1f) else .5f
    return visibleFloat(tab, PaneBox(pointerX - w * anchor, box.top, w, h), width, height)
}

/** 目标轮廓：换目标时平滑移动，离开目标时在原处淡出。 */
@Composable
internal fun BoxScope.PanePreview(target: () -> PaneBox?) {
    val palette = LocalDeskPalette.current
    val current = target()
    var shown by remember { mutableStateOf<PaneBox?>(null) }
    val rect = remember { Animatable(PaneBox(0f, 0f, 0f, 0f), PaneBoxConverter) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        val fresh = shown == null || alpha.value < .05f
        shown = current
        if (fresh) rect.snapTo(current) else rect.animateTo(current, deskTween(WorkbenchMotion.DROP_PREVIEW_MILLIS))
    }
    LaunchedEffect(current != null) {
        alpha.animateTo(if (current != null) 1f else 0f, deskTween(WorkbenchMotion.DROP_PREVIEW_MILLIS))
        if (current == null) shown = null
    }
    if (shown == null) return
    Box(Modifier.layout { measurable, _ ->
        val box = rect.value
        val child = measurable.measure(Constraints.fixed(box.width.dp.roundToPx().coerceAtLeast(0), box.height.dp.roundToPx().coerceAtLeast(0)))
        layout(child.width, child.height) { child.place(box.left.dp.roundToPx(), box.top.dp.roundToPx()) }
    }.zIndex(2.9f).graphicsLayer { this.alpha = alpha.value }
        .background(palette.accent.copy(alpha = .10f), RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius))
        .border(1.5.dp, palette.accent.copy(alpha = .72f), RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius))
        .clearAndSetSemantics { })
}
