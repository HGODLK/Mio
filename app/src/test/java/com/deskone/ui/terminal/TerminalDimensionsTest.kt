package com.deskone.ui.terminal

import com.deskone.data.terminal.TerminalConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalDimensionsTest {
    @Test
    fun visualConstantsMatchTaskSpec() {
        assertEquals(13, TerminalConfig.DEFAULT_FONT_SP)
        assertEquals(10, TerminalConfig.MIN_FONT_SP)
        assertEquals(24, TerminalConfig.MAX_FONT_SP)
        assertEquals(10, TerminalConfig.CONTENT_PADDING_DP)
        assertEquals(530, TerminalConfig.CURSOR_BLINK_MS)
        assertEquals(10_000, TerminalConfig.SCROLLBACK_LINES)
        assertEquals(80L, TerminalConfig.SIZE_DEBOUNCE_MS)
        assertEquals(1.35f, TerminalConfig.LINE_HEIGHT_MULTIPLIER, 0f)
        assertEquals(0xFF0E1014.toInt(), TerminalConfig.TERMINAL_BACKGROUND)
        assertEquals(0xFFDDE3EB.toInt(), TerminalConfig.TERMINAL_FOREGROUND)
    }

    @Test
    fun columnsAreFloorOfWidthDividedByCharWidth() {
        assertEquals(82, TerminalDimensions.columnsFor(640, 7.8f))
        assertEquals(62, TerminalDimensions.columnsFor(500, 8.0f))
        // 余数部分不足以放下一个字符时向下取整
        assertEquals(26, TerminalDimensions.columnsFor(213, 8.0f))
        assertEquals(2, TerminalDimensions.columnsFor(3, 8.0f))
        assertEquals(2, TerminalDimensions.columnsFor(0, 8.0f))
        assertEquals(2, TerminalDimensions.columnsFor(-10, 8.0f))
    }

    @Test
    fun rowsAreFloorOfHeightDividedByLineHeight() {
        assertEquals(10, TerminalDimensions.rowsFor(350, 35))
        assertEquals(9, TerminalDimensions.rowsFor(349, 35))
        assertEquals(2, TerminalDimensions.rowsFor(20, 35))
        assertEquals(2, TerminalDimensions.rowsFor(0, 35))
        assertEquals(2, TerminalDimensions.rowsFor(-5, 35))
    }

    @Test
    fun fontSizeIsConvertedFromSpWithDensityAndFontScale() {
        assertEquals(26, TerminalDimensions.fontSizePx(13, density = 2.0f))
        assertEquals(39, TerminalDimensions.fontSizePx(13, density = 3.0f))
        assertEquals(30, TerminalDimensions.fontSizePx(13, density = 2.0f, fontScale = 1.15f))
        assertEquals(20, TerminalDimensions.fontSizePx(10, density = 2.0f))
        assertEquals(48, TerminalDimensions.fontSizePx(24, density = 2.0f))
    }

    @Test
    fun lineHeightIsFontSizeTimesOnePointThirtyFive() {
        assertEquals(35, TerminalDimensions.lineHeightPx(26))
        assertEquals(41, TerminalDimensions.lineHeightPx(30))
        assertEquals(14, TerminalDimensions.lineHeightPx(10))
        assertEquals(32, TerminalDimensions.lineHeightPx(24))
        // 与 vendored TerminalRenderer 的 Math.round(textSize * 1.35f) 一致
        for (px in 10..80) {
            assertEquals(Math.round(px * 1.35f), TerminalDimensions.lineHeightPx(px))
        }
    }

    @Test
    fun fontSpIsClampedToTenThroughTwentyFour() {
        assertEquals(10, TerminalDimensions.clampFontSp(1))
        assertEquals(10, TerminalDimensions.clampFontSp(10))
        assertEquals(13, TerminalDimensions.clampFontSp(13))
        assertEquals(24, TerminalDimensions.clampFontSp(24))
        assertEquals(24, TerminalDimensions.clampFontSp(99))
    }

    @Test
    fun pinchScaleStepsFontByOneSpAtThresholds() {
        assertEquals(0, TerminalDimensions.fontSizeDeltaForScale(1.0f))
        assertEquals(0, TerminalDimensions.fontSizeDeltaForScale(1.09f))
        assertEquals(1, TerminalDimensions.fontSizeDeltaForScale(1.1f))
        assertEquals(0, TerminalDimensions.fontSizeDeltaForScale(0.95f))
        assertEquals(-1, TerminalDimensions.fontSizeDeltaForScale(0.9f))
    }
}
