package com.deskone.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** 第十二章：冷蓝灰配色 token 与 Material ColorScheme 必须一致，且不再包含珊瑚红。 */
class DeskPaletteTest {
    @Test fun lightPaletteUsesSpecifiedCoolBlueGrayTokens() {
        assertEquals(Color(0xFFF7F8FA), LightPalette.lowest)
        assertEquals(Color(0xFFFFFFFF), LightPalette.base)
        assertEquals(Color(0xFFF4F6F8), LightPalette.low)
        assertEquals(Color(0xFFF1F3F6), LightPalette.container)
        assertEquals(Color(0xFFE9EDF2), LightPalette.high)
        assertEquals(Color(0xFFDFE5EC), LightPalette.highest)
        assertEquals(Color(0xFF19212E), LightPalette.textPrimary)
        assertEquals(Color(0xFF485568), LightPalette.textSecondary)
        assertEquals(Color(0xFF758195), LightPalette.textMuted)
        assertEquals(Color(0xFF405F85), LightPalette.accent)
        assertEquals(Color(0x16405F85), LightPalette.accentSoft)
        assertEquals(Color(0xFFFFFFFF), LightPalette.onAccent)
        assertEquals(Color(0xFFE5EAF1), LightPalette.selected)
        assertEquals(Color(0xFFE1E5EA), LightPalette.border)
        assertEquals(Color(0xFF19212E), LightPalette.sendBg)
        assertEquals(Color(0xFFFFFFFF), LightPalette.sendFg)
    }

    @Test fun darkPaletteUsesSpecifiedCoolBlueGrayTokens() {
        assertEquals(Color(0xFF101114), DarkPalette.lowest)
        assertEquals(Color(0xFF141619), DarkPalette.base)
        assertEquals(Color(0xFF191C20), DarkPalette.low)
        assertEquals(Color(0xFF202328), DarkPalette.container)
        assertEquals(Color(0xFF292D33), DarkPalette.high)
        assertEquals(Color(0xFF343941), DarkPalette.highest)
        assertEquals(Color(0xFFE8EBF0), DarkPalette.textPrimary)
        assertEquals(Color(0xFFBBC3CF), DarkPalette.textSecondary)
        assertEquals(Color(0xFF909BAA), DarkPalette.textMuted)
        assertEquals(Color(0xFFA3B8D4), DarkPalette.accent)
        assertEquals(Color(0x20A3B8D4), DarkPalette.accentSoft)
        assertEquals(Color(0xFF172230), DarkPalette.onAccent)
        assertEquals(Color(0xFF30353E), DarkPalette.selected)
        assertEquals(Color(0xFF30343B), DarkPalette.border)
        assertEquals(Color(0xFFE8EBF0), DarkPalette.sendBg)
        assertEquals(Color(0xFF141619), DarkPalette.sendFg)
    }

    @Test fun hoverTokenMatchesLightBlack4PercentAndDarkWhite5Percent() {
        // Compose 的 sRGB Color 以 8 位量化透明度：4% → 10/255、5% → 13/255。
        assertEquals(0.04f, LightPalette.hover.alpha, 0.005f)
        assertEquals(0f, LightPalette.hover.red, 1e-4f)
        assertEquals(0f, LightPalette.hover.green, 1e-4f)
        assertEquals(0f, LightPalette.hover.blue, 1e-4f)
        assertEquals(0.05f, DarkPalette.hover.alpha, 0.005f)
        assertEquals(1f, DarkPalette.hover.red, 1e-4f)
        assertEquals(1f, DarkPalette.hover.green, 1e-4f)
        assertEquals(1f, DarkPalette.hover.blue, 1e-4f)
    }

    @Test fun materialSchemesFollowPaletteTokens() {
        assertEquals(LightPalette.accent, LightScheme.primary)
        assertEquals(LightPalette.onAccent, LightScheme.onPrimary)
        assertEquals(LightPalette.selected, LightScheme.primaryContainer)
        assertEquals(LightPalette.textPrimary, LightScheme.onPrimaryContainer)
        assertEquals(LightPalette.textSecondary, LightScheme.secondary)
        assertEquals(LightPalette.highest, LightScheme.secondaryContainer)
        assertEquals(LightPalette.base, LightScheme.background)
        assertEquals(LightPalette.base, LightScheme.surface)
        assertEquals(LightPalette.textPrimary, LightScheme.onSurface)
        assertEquals(LightPalette.low, LightScheme.surfaceVariant)
        assertEquals(LightPalette.textSecondary, LightScheme.onSurfaceVariant)
        assertEquals(LightPalette.border, LightScheme.outline)
        assertEquals(LightPalette.highest, LightScheme.outlineVariant)

        assertEquals(DarkPalette.accent, DarkScheme.primary)
        assertEquals(DarkPalette.onAccent, DarkScheme.onPrimary)
        assertEquals(DarkPalette.selected, DarkScheme.primaryContainer)
        assertEquals(DarkPalette.textPrimary, DarkScheme.onPrimaryContainer)
        assertEquals(DarkPalette.textSecondary, DarkScheme.secondary)
        assertEquals(DarkPalette.highest, DarkScheme.secondaryContainer)
        assertEquals(DarkPalette.base, DarkScheme.background)
        assertEquals(DarkPalette.base, DarkScheme.surface)
        assertEquals(DarkPalette.textPrimary, DarkScheme.onSurface)
        assertEquals(DarkPalette.high, DarkScheme.surfaceVariant)
        assertEquals(DarkPalette.textSecondary, DarkScheme.onSurfaceVariant)
        assertEquals(DarkPalette.border, DarkScheme.outline)
        assertEquals(DarkPalette.highest, DarkScheme.outlineVariant)
    }

    @Test fun coralAccentIsRemovedFromPalettesAndMaterialScheme() {
        val oldAccent = Color(0xFFFF7867)
        val oldContainer = Color(0xFFFFE4DE)
        val oldOnAccent = Color(0xFF321416)
        val oldOnContainer = Color(0xFF5D2021)
        for (palette in listOf(LightPalette, DarkPalette)) {
            assertNotEquals(oldAccent, palette.accent)
            assertNotEquals(oldAccent, palette.accentSoft)
            assertNotEquals(oldOnAccent, palette.onAccent)
        }
        assertNotEquals(oldAccent, LightScheme.primary)
        assertNotEquals(oldOnAccent, LightScheme.onPrimary)
        assertNotEquals(oldContainer, LightScheme.primaryContainer)
        assertNotEquals(oldOnContainer, LightScheme.onPrimaryContainer)
        assertNotEquals(oldAccent, DarkScheme.primary)
    }

    @Test fun semanticColorsAreKept() {
        // 删除 / 错误红、Git 增删、警告橙与各 Agent 识别色属于语义色，不随主题强调色替换。
        assertEquals(Color(0xFFC83645), LightPalette.danger)
        assertEquals(Color(0xFFE06C75), DarkPalette.danger)
        assertEquals(Color(0x265ABFA7), LightPalette.diffAddBg)
        assertEquals(Color(0x26E06C75), LightPalette.diffDelBg)
        assertEquals(Color(0xFFD9794A), DarkPalette.approval)
        assertEquals(Color(0xFF7EA8FF), DarkPalette.dshAccent)
        assertEquals(Color(0xFFE2A878), DarkPalette.claudeAccent)
        assertEquals(Color(0xFF6BD5B1), DarkPalette.agyAccent)
        assertEquals(Color(0xFF5FD38D), DarkPalette.cdp)
    }
}
