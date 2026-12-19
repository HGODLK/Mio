package com.deskone.ui.terminal

import com.deskone.data.terminal.TerminalConfig

/**
 * 终端尺寸与字号换算（纯 Kotlin，JVM 可单测）。
 *
 * 与 vendored `com.termux.view.TerminalView.updateSize`、`TerminalRenderer` 保持同一套公式：
 * 列数 = floor(有效宽 / 单字符宽)，行数 = floor(有效高 / 单行高)，行高 = 字号像素 × 1.35。
 * 有效宽高是卡片去掉 10dp 内容边距后的 TerminalView 实际尺寸。
 */
object TerminalDimensions {
    fun clampFontSp(sp: Int): Int = TerminalConfig.clampFontSp(sp)

    /** sp → 像素（考虑系统字体缩放）；结果与传给 TerminalView.setTextSize 的像素值一致。 */
    fun fontSizePx(sp: Int, density: Float, fontScale: Float = 1f): Int {
        require(density > 0f) { "density 必须大于 0" }
        require(fontScale > 0f) { "fontScale 必须大于 0" }
        return Math.round(sp * density * fontScale)
    }

    /** 单行像素高度 = 字号像素 × 1.35（四舍五入，与 TerminalRenderer 一致）。 */
    fun lineHeightPx(fontSizePx: Int): Int {
        require(fontSizePx > 0) { "fontSizePx 必须大于 0" }
        return Math.round(fontSizePx * TerminalConfig.LINE_HEIGHT_MULTIPLIER)
    }

    /** 列数 = floor(有效宽 / 单字符宽)，至少 2 列（TerminalEmulator.resize 下限）。 */
    fun columnsFor(availableWidthPx: Int, charWidthPx: Float): Int {
        require(charWidthPx > 0f) { "charWidthPx 必须大于 0" }
        if (availableWidthPx <= 0) return TerminalConfig.MIN_COLS
        return maxOf(TerminalConfig.MIN_COLS, (availableWidthPx / charWidthPx).toInt())
    }

    /** 行数 = floor(有效高 / 单行高)，至少 2 行。 */
    fun rowsFor(availableHeightPx: Int, lineHeightPx: Int): Int {
        require(lineHeightPx > 0) { "lineHeightPx 必须大于 0" }
        if (availableHeightPx <= 0) return TerminalConfig.MIN_ROWS
        return maxOf(TerminalConfig.MIN_ROWS, availableHeightPx / lineHeightPx)
    }

    /**
     * 双指缩放步进：累计缩放达到 ±10% 时字号变化 1sp，其余情况维持当前字号。
     * 返回 0 表示不调整（调用方继续累计缩放因子）。
     */
    fun fontSizeDeltaForScale(scale: Float): Int = when {
        scale >= 1.1f -> 1
        scale <= 0.9f -> -1
        else -> 0
    }
}
