package com.mio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.mio.ui.components.FileSymbol

private class FileDrag {
    var path by mutableStateOf<String?>(null)
    var start = Offset.Zero
    var cursor by mutableStateOf(Offset.Zero)
    var bounds = Rect.Zero
    var receive: ((String) -> Unit)? = null
}

private val LocalDrag = staticCompositionLocalOf<FileDrag?> { null }

@Composable
internal fun FileDragHost(content: @Composable () -> Unit) {
    val drag = remember { FileDrag() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    CompositionLocalProvider(LocalDrag provides drag) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
            content()
            drag.path?.let { path ->
                val progress = remember(path) { Animatable(0f) }
                LaunchedEffect(path) { progress.animateTo(1f, com.mio.motion.deskTween(150)) }
                Box(Modifier.graphicsLayer {
                    val pos = drag.start + (drag.cursor - drag.start) * progress.value - origin
                    translationX = pos.x - size.width / 2
                    translationY = pos.y - size.height / 2
                    scaleX = .7f + .3f * progress.value
                    scaleY = scaleX
                }) { FileSymbol(path, 24.dp) }
            }
        }
    }
}

internal fun Modifier.fileDrop(enabled: Boolean, insert: (String) -> Unit): Modifier = composed {
    val drag = LocalDrag.current ?: return@composed this
    if (!enabled) return@composed this
    val latest by rememberUpdatedState(insert)
    DisposableEffect(drag) {
        val receiver: (String) -> Unit = { latest(it) }
        drag.receive = receiver
        onDispose { if (drag.receive === receiver) drag.receive = null }
    }
    onGloballyPositioned { drag.bounds = it.boundsInWindow() }
}

internal fun Modifier.fileDrag(path: String, iconX: Int, menu: () -> Unit = {}): Modifier = composed {
    val drag = LocalDrag.current ?: return@composed this
    val haptic = LocalHapticFeedback.current
    val latest by rememberUpdatedState(menu)
    val bounds = remember { mutableStateOf(Rect.Zero) }
    onGloballyPositioned { bounds.value = it.boundsInWindow() }.pointerInput(drag, path) {
        var down = Offset.Zero
        try {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    down = bounds.value.topLeft + it
                    drag.start = Offset(bounds.value.left + iconX.dp.toPx(), bounds.value.center.y)
                    drag.cursor = down
                    drag.path = path
                },
                onDragCancel = { drag.path = null },
                onDragEnd = {
                    drag.path = null
                    if (drag.bounds.contains(drag.cursor)) drag.receive?.invoke(path)
                    else if ((drag.cursor - down).getDistance() < viewConfiguration.touchSlop) latest()
                }
            ) { change, delta -> change.consume(); drag.cursor += delta }
        } finally { if (drag.path == path) drag.path = null }
    }
}
