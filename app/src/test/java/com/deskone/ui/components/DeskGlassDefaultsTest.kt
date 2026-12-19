package com.deskone.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskGlassDefaultsTest {
    @Test fun glassParametersMatchChapterSix() {
        assertEquals(30f, DeskGlassDefaults.BlurRadius.value, 0f)
        assertEquals(1f, DeskGlassDefaults.BorderWidth.value, 0f)
        // 基础颜色：浅色 #FFFFFF / 深色 #17191D
        assertEquals(Color(0xFFFFFFFF), DeskGlassDefaults.LightBase)
        assertEquals(Color(0xFF17191D), DeskGlassDefaults.DarkBase)
        // 各档位不透明度
        assertEquals(0.68f, DeskGlassDefaults.RegularLightAlpha, 0.0001f)
        assertEquals(0.64f, DeskGlassDefaults.RegularDarkAlpha, 0.0001f)
        assertEquals(0.66f, DeskGlassDefaults.SidebarLightAlpha, 0.0001f)
        assertEquals(0.62f, DeskGlassDefaults.SidebarDarkAlpha, 0.0001f)
        assertEquals(0.72f, DeskGlassDefaults.ComposerLightAlpha, 0.0001f)
        assertEquals(0.68f, DeskGlassDefaults.ComposerDarkAlpha, 0.0001f)
        assertEquals(0.76f, DeskGlassDefaults.SettingsLightAlpha, 0.0001f)
        assertEquals(0.72f, DeskGlassDefaults.SettingsDarkAlpha, 0.0001f)
        // 描边：浅色黑色 9%、深色白色 12%
        assertEquals(0.09f, DeskGlassDefaults.LightBorderAlpha, 0.0001f)
        assertEquals(0.12f, DeskGlassDefaults.DarkBorderAlpha, 0.0001f)
        // API 31 以下高不透明度兼容：浅 0.95 / 深 0.94
        assertEquals(0.95f, DeskGlassDefaults.FallbackLightAlpha, 0.0001f)
        assertEquals(0.94f, DeskGlassDefaults.FallbackDarkAlpha, 0.0001f)
        assertTrue(DeskGlassDefaults.FallbackLightAlpha > DeskGlassDefaults.RegularLightAlpha)
        assertTrue(DeskGlassDefaults.FallbackDarkAlpha > DeskGlassDefaults.RegularDarkAlpha)
        // 旧名兼容：ComposerPane 引用的输入框档位与圆角。
        assertEquals(DeskGlassDefaults.ComposerLightAlpha, DeskGlassDefaults.LightContainerAlpha, 0f)
        assertEquals(DeskGlassDefaults.ComposerDarkAlpha, DeskGlassDefaults.DarkContainerAlpha, 0f)
        assertEquals(DeskGlassDefaults.ComposerCornerRadius, DeskGlassDefaults.CornerRadius)
        assertEquals(0.12f, DeskGlassDefaults.BorderAlpha, 0.0001f)
    }

    @Test fun radiiMatchChapterSix() {
        assertEquals(20f, DeskGlassDefaults.WindowCornerRadius.value, 0f)
        assertEquals(20f, DeskGlassDefaults.SidebarCornerRadius.value, 0f)
        assertEquals(24f, DeskGlassDefaults.SettingsCornerRadius.value, 0f)
        assertEquals(22f, DeskGlassDefaults.DialogCornerRadius.value, 0f)
        assertEquals(18f, DeskGlassDefaults.MenuCornerRadius.value, 0f)
        assertEquals(16f, DeskGlassDefaults.WorkspaceCardCornerRadius.value, 0f)
        assertEquals(12f, DeskGlassDefaults.ThreadSelectedCornerRadius.value, 0f)
        assertEquals(10f, DeskGlassDefaults.MenuRowCornerRadius.value, 0f)
        assertEquals(99f, DeskGlassDefaults.PillCornerRadius.value, 0f)
        assertEquals(26f, DeskGlassDefaults.ComposerCornerRadius.value, 0f)
    }

    @Test fun containerAlphaUsesToneAndCapsReadabilityBoostAtTenPercent() {
        assertEquals(0.68f, DeskGlassDefaults.containerAlpha(GlassTone.Regular, light = true), 0.0001f)
        assertEquals(0.64f, DeskGlassDefaults.containerAlpha(GlassTone.Regular, light = false), 0.0001f)
        assertEquals(0.66f, DeskGlassDefaults.containerAlpha(GlassTone.Sidebar, light = true), 0.0001f)
        assertEquals(0.62f, DeskGlassDefaults.containerAlpha(GlassTone.Sidebar, light = false), 0.0001f)
        assertEquals(0.72f, DeskGlassDefaults.containerAlpha(GlassTone.Composer, light = true), 0.0001f)
        assertEquals(0.68f, DeskGlassDefaults.containerAlpha(GlassTone.Composer, light = false), 0.0001f)
        assertEquals(0.76f, DeskGlassDefaults.containerAlpha(GlassTone.Settings, light = true), 0.0001f)
        assertEquals(0.72f, DeskGlassDefaults.containerAlpha(GlassTone.Settings, light = false), 0.0001f)
        // 背景复杂时允许提高最多 0.10，再大的补偿也被夹住。
        assertEquals(0.78f, DeskGlassDefaults.containerAlpha(GlassTone.Regular, light = true, readabilityBoost = 0.10f), 0.0001f)
        assertEquals(0.78f, DeskGlassDefaults.containerAlpha(GlassTone.Regular, light = true, readabilityBoost = 0.50f), 0.0001f)
        // 负补偿不降低基础不透明度。
        assertEquals(0.68f, DeskGlassDefaults.containerAlpha(GlassTone.Regular, light = true, readabilityBoost = -0.20f), 0.0001f)
        // 颜色与圆角辅助函数保持一致。
        assertEquals(Color(0xFFFFFFFF).copy(alpha = 0.66f), DeskGlassDefaults.containerColor(GlassTone.Sidebar, light = true))
        assertEquals(Color(0xFF17191D).copy(alpha = 0.62f), DeskGlassDefaults.containerColor(GlassTone.Sidebar, light = false))
        // Color 内部按 8 位量化 alpha（0.95 → 242/255 ≈ 0.949），比较时留少量量化误差。
        assertEquals(DeskGlassDefaults.FallbackLightAlpha, DeskGlassDefaults.fallbackColor(true).alpha, 0.002f)
        assertEquals(DeskGlassDefaults.FallbackDarkAlpha, DeskGlassDefaults.fallbackColor(false).alpha, 0.002f)
        assertEquals(DeskGlassDefaults.DarkBorderAlpha, DeskGlassDefaults.borderColor(false).alpha, 0.002f)
        assertEquals(DeskGlassDefaults.LightBorderAlpha, DeskGlassDefaults.borderColor(true).alpha, 0.002f)
    }
}