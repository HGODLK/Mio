package com.deskone.data.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopViewportTest {
    @Test
    fun `默认桌面视口为 1920x1080 100% 适应宽度`() {
        val d = DesktopViewport()
        assertEquals(1920, d.width)
        assertEquals(1080, d.height)
        assertEquals(100, d.zoom)
        assertEquals(BrowserFitMode.FIT_WIDTH, d.fitMode)
        assertTrue(d.desktop)
        assertEquals("1920×1080", d.resolutionLabel)
        assertEquals(BrowserFitMode.FIT_WIDTH, DesktopViewport.DEFAULT.fitMode)
        assertTrue(DesktopViewport.DEFAULT.desktop)
    }

    @Test
    fun `预设分辨率均为合法设置`() {
        assertEquals(
            listOf(1280 to 720, 1366 to 768, 1440 to 900, 1600 to 900, 1920 to 1080, 2560 to 1440, 3840 to 2160),
            DesktopViewport.RESOLUTION_PRESETS,
        )
        DesktopViewport.RESOLUTION_PRESETS.forEach { (w, h) ->
            val d = DesktopViewport(width = w, height = h)
            assertEquals(w, d.width)
            assertEquals(h, d.height)
            assertNull(DesktopViewport.validateResolution(w, h))
            assertTrue(DesktopViewport.isPresetResolution(w, h))
        }
        assertEquals(
            listOf(25, 33, 40, 50, 60, 67, 75, 80, 90, 100, 110, 125, 150, 175, 200),
            DesktopViewport.ZOOM_PRESETS,
        )
    }

    @Test
    fun `自定义分辨率与缩放边界`() {
        // 边界内
        DesktopViewport(640, 360, 25)
        DesktopViewport(3840, 2160, 200) // 8,294,400 像素正好在上限
        // 越界
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(639, 720) }
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(3841, 720) }
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(640, 359) }
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(640, 2561) }
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(3840, 2161) }
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(1920, 1080, 24) }
        assertThrows(IllegalArgumentException::class.java) { DesktopViewport(1920, 1080, 201) }
        // 校验函数给出人可读原因
        assertNull(DesktopViewport.validateResolution(3840, 2160))
        assertNotNull(DesktopViewport.validateResolution(null, 720))
        assertNotNull(DesktopViewport.validateResolution(640, null))
        assertNotNull(DesktopViewport.validateResolution(639, 720))
        assertNotNull(DesktopViewport.validateResolution(3840, 2161))
    }

    @Test
    fun `缩放档位步进按预设列表移动并在两端停住`() {
        assertEquals(110, DesktopViewport.DEFAULT.stepZoom(1).zoom)
        assertEquals(90, DesktopViewport.DEFAULT.stepZoom(-1).zoom)
        assertEquals(25, DesktopViewport(zoom = 25).stepZoom(-1).zoom)
        assertEquals(200, DesktopViewport(zoom = 200).stepZoom(1).zoom)
        assertEquals(75, DesktopViewport(zoom = 70).stepZoom(1).zoom)
        assertEquals(67, DesktopViewport(zoom = 70).stepZoom(-1).zoom)
        assertEquals(100, DesktopViewport(zoom = 90).stepZoom(1).zoom)
        assertEquals(100, DesktopViewport(zoom = 110).stepZoom(-1).zoom)
        // 缩放设置本身夹取到 25~200
        assertEquals(25, DesktopViewport(zoom = 25).withZoom(1).zoom)
        assertEquals(200, DesktopViewport(zoom = 200).withZoom(999).zoom)
        assertEquals(75, DesktopViewport(zoom = 100).withZoom(75).zoom)
    }

    @Test
    fun `fitMode 协议字符串解析`() {
        assertEquals(BrowserFitMode.FIT_WIDTH, BrowserFitMode.fromWire("fit-width"))
        assertEquals(BrowserFitMode.FIT_CONTAIN, BrowserFitMode.fromWire("fit-contain"))
        assertEquals(BrowserFitMode.ACTUAL_SIZE, BrowserFitMode.fromWire("actual-size"))
        assertEquals(BrowserFitMode.FIT_WIDTH, BrowserFitMode.fromWire("FIT_WIDTH"))
        assertEquals(BrowserFitMode.ACTUAL_SIZE, BrowserFitMode.fromWire("actual_size"))
        assertEquals(BrowserFitMode.FIT_CONTAIN, BrowserFitMode.fromWire(" FIT-CONTAIN "))
        assertNull(BrowserFitMode.fromWire("contain"))
        assertNull(BrowserFitMode.fromWire(""))
        assertNull(BrowserFitMode.fromWire(null))
        assertEquals(listOf("fit-width", "fit-contain", "actual-size"), BrowserFitMode.entries.map { it.wire })
    }

    @Test
    fun `持久化恢复兼容旧数据并回退非法值`() {
        assertEquals(DesktopViewport(1280, 720, 75, BrowserFitMode.FIT_CONTAIN, false),
            DesktopViewport.restore(1280, 720, 75, "fit-contain", false))
        // 旧版本允许 320×320，新范围不允许：分辨率回退默认，保留其余可用偏好
        val restored = DesktopViewport.restore(320, 320, 150, "actual-size", false)
        assertEquals(1920, restored.width)
        assertEquals(1080, restored.height)
        assertEquals(150, restored.zoom)
        assertEquals(BrowserFitMode.ACTUAL_SIZE, restored.fitMode)
        assertEquals(false, restored.desktop)
        // 未知显示方式回退适应宽度
        assertEquals(BrowserFitMode.FIT_WIDTH, DesktopViewport.restore(1920, 1080, 100, "bogus", true).fitMode)
        // 越界缩放被夹取
        assertEquals(25, DesktopViewport.restore(1920, 1080, 5, null, true).zoom)
        assertEquals(200, DesktopViewport.restore(1920, 1080, 900, null, true).zoom)
    }
}
