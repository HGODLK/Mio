package com.deskone.ui.components

import androidx.compose.ui.graphics.Color
import com.deskone.state.PANE_GAP_DP
import com.deskone.state.PANE_SNAP_DETACH_DP
import com.deskone.state.PANE_SNAP_ENTER_DP
import com.deskone.ui.workbench.PaneDividerDefaults
import org.junit.Assert.assertEquals
import org.junit.Test

class PaneDividerDefaultsTest {
    @Test fun handleAppearanceMatchesChapterFive() {
        assertEquals(10f, PaneDividerDefaults.Gap.value, 0f)
        assertEquals(PANE_GAP_DP, PaneDividerDefaults.Gap.value, 0f)
        assertEquals(4f, PaneDividerDefaults.Thickness.value, 0f)
        assertEquals(36f, PaneDividerDefaults.Length.value, 0f)
        assertEquals(5f, PaneDividerDefaults.HoverThickness.value, 0f)
        assertEquals(48f, PaneDividerDefaults.HoverLength.value, 0f)
        assertEquals(6f, PaneDividerDefaults.DragThickness.value, 0f)
        assertEquals(56f, PaneDividerDefaults.DragLength.value, 0f)
        assertEquals(99f, PaneDividerDefaults.CornerRadius.value, 0f)
        assertEquals(10f, PaneDividerDefaults.MouseHit.value, 0f)
        assertEquals(20f, PaneDividerDefaults.TouchHit.value, 0f)
        assertEquals(6f, PANE_SNAP_ENTER_DP, 0f)
        assertEquals(10f, PANE_SNAP_DETACH_DP, 0f)
    }

    @Test fun animationsUseFixedNonBouncyDurations() {
        assertEquals(140, PaneDividerDefaults.HoverEnterMillis)
        assertEquals(160, PaneDividerDefaults.HoverExitMillis)
        assertEquals(90, PaneDividerDefaults.PressMillis)
        assertEquals(180, PaneDividerDefaults.ReleaseMillis)
    }

    @Test fun colorsMatchLightAndDarkSpec() {
        assertEquals(Color(0xFFC8CED8), PaneDividerDefaults.LightDefault)
        assertEquals(Color(0xFF929DAE), PaneDividerDefaults.LightHover)
        assertEquals(Color(0xFF536987), PaneDividerDefaults.LightDrag)
        assertEquals(Color(0xFF454B55), PaneDividerDefaults.DarkDefault)
        assertEquals(Color(0xFF778294), PaneDividerDefaults.DarkHover)
        assertEquals(Color(0xFFA3B8D4), PaneDividerDefaults.DarkDrag)
        assertEquals(PaneDividerDefaults.LightDefault, PaneDividerDefaults.defaultColor(light = true))
        assertEquals(PaneDividerDefaults.DarkHover, PaneDividerDefaults.hoverColor(light = false))
        assertEquals(PaneDividerDefaults.DarkDrag, PaneDividerDefaults.dragColor(light = false))
    }
}