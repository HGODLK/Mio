package com.deskone.ui.terminal

import android.annotation.SuppressLint
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.termux.view.TerminalView
import kotlin.math.abs

internal fun terminalTopRow(start: Int, movedRows: Int, history: Int): Int =
    (start - movedRows).coerceIn(-history.coerceAtLeast(0), 0)

/** 触屏沿用终端的惯性滚动。模拟器鼠标竖拖回看，横拖或按住 Shift 保留文本选择。 */
@SuppressLint("ClickableViewAccessibility")
internal fun TerminalView.enableHistoryScroll() {
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var x = 0f
    var y = 0f
    var start = 0
    var scrolling = false
    var selecting = false
    setOnTouchListener { _, event ->
        val emulator = mEmulator ?: return@setOnTouchListener false
        val mouse = event.isFromSource(InputDevice.SOURCE_MOUSE)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                scrolling = false
                selecting = isSelectingText || event.metaState and android.view.KeyEvent.META_SHIFT_ON != 0
                x = event.x
                y = event.y
                start = topRow
            }
            MotionEvent.ACTION_MOVE -> {
                if (!mouse || selecting || emulator.isMouseTrackingActive || emulator.isAlternateBufferActive)
                    return@setOnTouchListener false
                val dy = event.y - y
                if (!scrolling) {
                    val dx = event.x - x
                    if (dx * dx + dy * dy < slop * slop) return@setOnTouchListener false
                    if (abs(dx) >= abs(dy)) {
                        selecting = true
                        return@setOnTouchListener false
                    }
                    scrolling = true
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    onTouchEvent(cancel)
                    cancel.recycle()
                }
                val rowHeight = height.toFloat() / emulator.mRows.coerceAtLeast(1)
                topRow = terminalTopRow(start, (dy / rowHeight.coerceAtLeast(1f)).toInt(), emulator.screen.activeTranscriptRows)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val consumed = scrolling
                scrolling = false
                return@setOnTouchListener consumed
            }
        }
        scrolling
    }
    setOnGenericMotionListener { _, event ->
        val emulator = mEmulator ?: return@setOnGenericMotionListener false
        if (event.action != MotionEvent.ACTION_SCROLL || emulator.isMouseTrackingActive || emulator.isAlternateBufferActive)
            return@setOnGenericMotionListener false
        val axis = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (axis == 0f) return@setOnGenericMotionListener false
        val delta = (axis * 3).toInt().takeIf { it != 0 } ?: if (axis > 0) 1 else -1
        topRow = terminalTopRow(topRow, delta, emulator.screen.activeTranscriptRows)
        invalidate()
        true
    }
}
