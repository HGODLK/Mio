package com.deskone.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskGlassDefaultsTest {
    @Test fun musicOneMioGlassParametersStayInRequestedRanges() {
        assertEquals(26f, DeskGlassDefaults.BlurRadius.value, 0f)
        assertTrue(DeskGlassDefaults.BlurRadius.value in 24f..28f)
        assertEquals(28f, DeskGlassDefaults.CornerRadius.value, 0f)
        assertTrue(DeskGlassDefaults.DarkContainerAlpha in 0.72f..0.78f)
        assertTrue(DeskGlassDefaults.LightContainerAlpha in 0.72f..0.78f)
        assertEquals(0.12f, DeskGlassDefaults.BorderAlpha, 0.0001f)
        assertTrue(DeskGlassDefaults.FallbackDarkAlpha > DeskGlassDefaults.DarkContainerAlpha)
        assertTrue(DeskGlassDefaults.FallbackLightAlpha > DeskGlassDefaults.LightContainerAlpha)
    }
}
