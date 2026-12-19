package com.deskone.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 外观主题选择的纯逻辑：三档映射、即时生效写回值与预览规格。 */
class AppearanceThemeLogicTest {
    @Test
    fun themeModeMapsThreeWayPreference() {
        assertEquals(ThemeMode.SYSTEM, themeModeOf(null))
        assertEquals(ThemeMode.LIGHT, themeModeOf(true))
        assertEquals(ThemeMode.DARK, themeModeOf(false))
        assertEquals(ThemeMode.entries.toList(), listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK))
    }

    @Test
    fun themeLightOfMapsBackToStoredPreference() {
        assertNull(themeLightOf(ThemeMode.SYSTEM))
        assertEquals(true, themeLightOf(ThemeMode.LIGHT))
        assertEquals(false, themeLightOf(ThemeMode.DARK))
        ThemeMode.entries.forEach { mode ->
            assertEquals(mode, themeModeOf(themeLightOf(mode)))
        }
    }

    @Test
    fun previewSpecUsesSplitForSystemAndCurrentBrightness() {
        val systemDark = themePreviewSpec(ThemeMode.SYSTEM, systemDark = true)
        assertFalse(systemDark.light)
        assertTrue(systemDark.split)

        val systemLight = themePreviewSpec(ThemeMode.SYSTEM, systemDark = false)
        assertTrue(systemLight.light)
        assertTrue(systemLight.split)

        val light = themePreviewSpec(ThemeMode.LIGHT, systemDark = true)
        assertTrue(light.light)
        assertFalse(light.split)

        val dark = themePreviewSpec(ThemeMode.DARK, systemDark = false)
        assertFalse(dark.light)
        assertFalse(dark.split)
    }
}