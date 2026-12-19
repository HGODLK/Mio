package com.deskone.motion

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp

@Stable
class DrawerMotion(open: Boolean) {
    var value by mutableFloatStateOf(if (open) 1f else 0f)
        private set
    private var dragging by mutableStateOf(false)
    private var release by mutableIntStateOf(0)
    private var speed = 0f

    @Composable
    fun Follow(open: Boolean) {
        LaunchedEffect(open, dragging, release) {
            if (dragging) return@LaunchedEffect
            val target = if (open) 1f else 0f
            if (value != target) {
                animate(value, target, speed, deskSpring(340f, 0.001f)) { position, velocity ->
                    if (!dragging) {
                        value = position.coerceIn(0f, 1f)
                        speed = velocity
                    }
                }
            }
            speed = 0f
        }
    }

    fun gestures(open: Boolean, onChange: (Boolean) -> Unit): Modifier = Modifier.pointerInput(open) {
        val width = minOf(320.dp.toPx(), size.width.toFloat()).coerceAtLeast(1f)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.x > (if (open) width else 24.dp.toPx())) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, delta ->
                if (if (open) delta < 0 else delta > 0) {
                    change.consume()
                    dragging = true
                    value = (value + delta / width).coerceIn(0f, 1f)
                }
            } ?: return@awaitEachGesture
            try {
                tracker.addPosition(start.uptimeMillis, start.position)
                val completed = horizontalDrag(start.id) { change ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    value = (value + change.positionChange().x / width).coerceIn(0f, 1f)
                    change.consume()
                }
                speed = if (completed) (tracker.calculateVelocity().x / width).coerceIn(-8f, 8f) else 0f
                if (completed) onChange(value + speed * 0.12f >= 0.5f)
            } finally {
                dragging = false
                release++
            }
        }
    }
}
