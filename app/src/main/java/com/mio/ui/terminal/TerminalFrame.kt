package com.mio.ui.terminal

import android.annotation.SuppressLint
import android.content.Context
import android.widget.FrameLayout
import com.termux.view.TerminalView
import kotlin.math.ceil

/** 光标落在可视区以下时画面需要上移的距离，与模拟器缩小行数后的结果一致。 */
internal fun cursorShift(cursorRow: Int, rows: Int, height: Int, available: Int): Int {
    if (rows <= 0 || available >= height) return 0
    val bottom = ceil((cursorRow + 1) * (height.toFloat() / rows)).toInt()
    return (bottom - available).coerceIn(0, height - available)
}

/** 重排后仍停在原来阅读的内容：按顶行在全部内容中的位置换算。 */
internal fun keptTopRow(top: Int, historyBefore: Int, rowsBefore: Int, historyAfter: Int, rowsAfter: Int, sameColumns: Boolean): Int {
    if (top >= 0) return 0
    val before = historyBefore + top
    val position = if (sameColumns) before
    else (before.toLong() * (historyAfter + rowsAfter) / (historyBefore + rowsBefore).coerceAtLeast(1)).toInt()
    return (position - historyAfter).coerceIn(-historyAfter.coerceAtLeast(0), 0)
}

/** 尺寸或字号变化会让终端回到底部；正在回看时恢复阅读位置。 */
internal inline fun TerminalView.keepReading(change: () -> Unit) {
    val before = mEmulator
    if (before == null || topRow >= 0 || before.isAlternateBufferActive) return change()
    val top = topRow
    val history = before.screen.activeTranscriptRows
    val rows = before.mRows
    val columns = before.mColumns
    change()
    val after = mEmulator ?: return
    if (after.mRows == rows && after.mColumns == columns) return
    topRow = keptTopRow(top, history, rows, after.screen.activeTranscriptRows, after.mRows, after.mColumns == columns)
    invalidate()
}

/**
 * 终端容器：窗口动画、拖动分隔线和键盘升降期间保持原行列，只裁剪画面；
 * 尺寸停稳后才交给 TerminalView 重排一次。
 */
@SuppressLint("ViewConstructor")
internal class TerminalFrame(context: Context, private val terminal: TerminalView, private val inset: Int) : FrameLayout(context) {
    private var childWidth = 0
    private var childHeight = 0
    private var wantedWidth = 0
    private var wantedHeight = 0
    private val settle = Runnable { childWidth = 0; requestLayout() }

    init {
        setPadding(inset, inset, inset, inset)
        addView(terminal)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val innerWidth = (width - inset * 2).coerceAtLeast(0)
        val innerHeight = (height - inset * 2).coerceAtLeast(0)
        if (childWidth <= 0 || childHeight <= 0) {
            removeCallbacks(settle)
            childWidth = innerWidth
            childHeight = innerHeight
        } else if (innerWidth != wantedWidth || innerHeight != wantedHeight) {
            removeCallbacks(settle)
            if (innerWidth != childWidth || innerHeight != childHeight) postDelayed(settle, SETTLE_MILLIS)
        }
        wantedWidth = innerWidth
        wantedHeight = innerHeight
        terminal.measure(MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val emulator = terminal.mEmulator
        val shift = if (emulator == null || terminal.topRow < 0) 0
        else cursorShift(emulator.cursorRow, emulator.mRows, childHeight, wantedHeight)
        terminal.keepReading { terminal.layout(inset, inset - shift, inset + childWidth, inset - shift + childHeight) }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle)
        // 再次显示时直接采用当时的尺寸。
        childWidth = 0
        super.onDetachedFromWindow()
    }

    private companion object { const val SETTLE_MILLIS = 110L }
}
