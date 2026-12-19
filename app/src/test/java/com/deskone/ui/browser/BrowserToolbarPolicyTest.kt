package com.deskone.ui.browser

import com.deskone.data.browser.DesktopViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserToolbarPolicyTest {
    @Test
    fun `宽度档位在阈值处切换且非法宽度按最紧凑处理`() {
        assertEquals(BrowserToolbarDensity.COMPACT, BrowserToolbarPolicy.densityFor(0f))
        assertEquals(BrowserToolbarDensity.COMPACT, BrowserToolbarPolicy.densityFor(319f))
        assertEquals(BrowserToolbarDensity.COMPACT, BrowserToolbarPolicy.densityFor(419.9f))
        assertEquals(BrowserToolbarDensity.MEDIUM, BrowserToolbarPolicy.densityFor(420f))
        assertEquals(BrowserToolbarDensity.MEDIUM, BrowserToolbarPolicy.densityFor(559.9f))
        assertEquals(BrowserToolbarDensity.WIDE, BrowserToolbarPolicy.densityFor(560f))
        assertEquals(BrowserToolbarDensity.WIDE, BrowserToolbarPolicy.densityFor(1480f))
        assertEquals(BrowserToolbarDensity.COMPACT, BrowserToolbarPolicy.densityFor(-1f))
        assertEquals(BrowserToolbarDensity.COMPACT, BrowserToolbarPolicy.densityFor(Float.NaN))
        assertEquals(BrowserToolbarDensity.COMPACT, BrowserToolbarPolicy.densityFor(Float.POSITIVE_INFINITY))
    }

    @Test
    fun `分辨率入口随宽度收起文案而百分比与缩放三件套始终常驻`() {
        val custom = DesktopViewport(1280, 800, 100)
        val wide = DesktopViewport()
        // 宽窗格保留原“1280×800 · 100%”完整入口，仍可打开视口弹层。
        assertEquals("1280×800 · 100%", BrowserToolbarPolicy.entryLabel(BrowserToolbarDensity.WIDE, custom))
        assertEquals("1920×1080 · 100%", BrowserToolbarPolicy.entryLabel(BrowserToolbarDensity.WIDE, wide))
        // 中等宽度只留分辨率，避免与旁边常驻的百分比重复。
        assertEquals("1280×800", BrowserToolbarPolicy.entryLabel(BrowserToolbarDensity.MEDIUM, custom))
        // 窄窗格收起独立入口，由常驻百分比打开同一个弹层，把宽度让给地址栏。
        assertNull(BrowserToolbarPolicy.entryLabel(BrowserToolbarDensity.COMPACT, custom))
        // 缩放三件套（− 百分比 +）的宽度计入每个档位，任何宽度都不会被收起。
        for (density in BrowserToolbarDensity.entries) {
            assertTrue(density.name, BrowserToolbarPolicy.fixedWidthDp(density) >= BrowserToolbarPolicy.ZOOM_CONTROL_WIDTH_DP)
        }
    }

    @Test
    fun `最小窗格宽度起地址输入框仍保留可用宽度`() {
        // 320dp 是 PaneLayout 给浏览器窗格的最小宽度；手机抽屉约为屏宽 90%，常见机型也在这之上。
        for (width in listOf(320f, 324f, 360f, 412f, 480f, 560f, 720f, 1100f)) {
            val density = BrowserToolbarPolicy.densityFor(width)
            val address = BrowserToolbarPolicy.addressWidthDp(width)
            assertTrue("width=$width density=$density address=$address", address >= BrowserToolbarPolicy.ADDRESS_MIN_WIDTH_DP)
        }
        // 档位切换点附近地址栏宽度连续可用，不会出现某档位一出现就把地址栏挤到阈值以下。
        for (width in listOf(419f, 420f, 421f, 559f, 560f, 561f)) {
            val address = BrowserToolbarPolicy.addressWidthDp(width)
            assertTrue("width=$width address=$address", address >= BrowserToolbarPolicy.ADDRESS_MIN_WIDTH_DP)
        }
        // 逐 dp 扫一遍 320～900dp，确认没有任何宽度掉到阈值以下。
        var width = 320
        while (width <= 900) {
            val address = BrowserToolbarPolicy.addressWidthDp(width.toFloat())
            assertTrue("width=$width address=$address", address >= BrowserToolbarPolicy.ADDRESS_MIN_WIDTH_DP)
            width += 1
        }
    }
}