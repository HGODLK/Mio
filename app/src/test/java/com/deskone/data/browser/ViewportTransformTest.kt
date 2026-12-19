package com.deskone.data.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTransformTest {
    private val fitWidth = ViewportTransform(
        renderWidth = 1920,
        renderHeight = 2133,
        displayWidth = 720,
        displayHeight = 800,
        scale = 0.375f,
        offsetX = 0f,
        offsetY = 0f,
    )

    @Test
    fun `适应宽度下显示坐标按一次逆变换得到渲染坐标`() {
        // 720×800 卡片，1920 宽桌面按 0.375 缩放，高度 800/0.375≈2133
        assertEquals(0f, fitWidth.renderX(0f), 0.001f)
        assertEquals(0f, fitWidth.renderY(0f), 0.001f)
        assertEquals(960f, fitWidth.renderX(360f), 0.001f)
        assertEquals(1066.667f, fitWidth.renderY(400f), 0.001f)
        assertEquals(1917.333f, fitWidth.renderX(719f), 0.01f)
        assertEquals(2130.667f, fitWidth.renderY(799f), 0.01f)
        // 正向映射与逆映射互为反函数
        val renderX = fitWidth.renderX(123.5f)
        val renderY = fitWidth.renderY(456.25f)
        assertEquals(123.5f, fitWidth.displayX(renderX), 0.001f)
        assertEquals(456.25f, fitWidth.displayY(renderY), 0.001f)
        // 中心点对应关系：显示中心 → 渲染中心
        assertEquals(960f, fitWidth.renderX(360f), 0.01f)
        assertEquals(1066.667f, fitWidth.renderY(400f), 0.01f)
        assertTrue(fitWidth.containsDisplay(719.9f, 799.9f))
        assertTrue(!fitWidth.containsDisplay(720f, 0f))
        assertTrue(fitWidth.containsRender(1919.9f, 2132.9f))
        assertTrue(!fitWidth.containsRender(-0.1f, 0f))
        assertTrue(!fitWidth.containsRender(0f, 2133f))
    }

    @Test
    fun `完整显示模式允许留白且留白区域不产生点击`() {
        // 1920×1080 桌面放进 720×800 卡片：scale=0.375，显示 720×405，上下各留白 197.5
        val contain = ViewportTransform(
            renderWidth = 1920,
            renderHeight = 1080,
            displayWidth = 720,
            displayHeight = 800,
            scale = 0.375f,
            offsetX = 0f,
            offsetY = 197.5f,
        )
        assertEquals(0f, contain.displayX(0f), 0.001f)
        assertEquals(197.5f, contain.displayY(0f), 0.001f)
        assertEquals(602.5f, contain.displayY(1080f), 0.01f)
        // 顶部留白中心
        assertNull(contain.screenshotToRender(360f, 50f, 720, 800))
        // 底边留白
        assertNull(contain.screenshotToRender(360f, 700f, 720, 800))
        // 内容左上角
        val topLeft = contain.screenshotToRender(0f, 198f, 720, 800)
        assertNotNull(topLeft)
        assertEquals(0f, topLeft!!.x, 0.01f)
        assertEquals(1.333f, topLeft.y, 0.05f)
        // 内容右下角（显示坐标约 (719, 602)）
        val bottomRight = contain.screenshotToRender(719f, 602f, 720, 800)
        assertNotNull(bottomRight)
        assertEquals(1917.333f, bottomRight!!.x, 0.05f)
        assertEquals(1078.667f, bottomRight.y, 0.05f)
        // 中心点：显示中心 (360,400) 正好是内容中心 (960,540)
        val center = contain.screenshotToRender(360f, 400f, 720, 800)
        assertNotNull(center)
        assertEquals(960f, center!!.x, 0.05f)
        assertEquals(540f, center.y, 0.05f)
    }

    @Test
    fun `实际尺寸模式平移偏移同样只做一次逆变换`() {
        // 渲染缓冲 1920×1080，卡片 720×800 只看其中一块：pan=(1200,280)
        val actual = ViewportTransform(
            renderWidth = 1920,
            renderHeight = 1080,
            displayWidth = 720,
            displayHeight = 800,
            scale = 1f,
            offsetX = -1200f,
            offsetY = -280f,
        )
        val topLeft = actual.screenshotToRender(0f, 0f, 720, 800)
        assertNotNull(topLeft)
        assertEquals(1200f, topLeft!!.x, 0.001f)
        assertEquals(280f, topLeft.y, 0.001f)
        val bottomRight = actual.screenshotToRender(719f, 799f, 720, 800)
        assertNotNull(bottomRight)
        assertEquals(1919f, bottomRight!!.x, 0.001f)
        assertEquals(1079f, bottomRight.y, 0.001f)
        assertNull(actual.screenshotToRender(720f, 0f, 720, 800))
        assertNull(actual.screenshotToRender(0f, 800f, 720, 800))
    }

    @Test
    fun `降采样截图按图片宽高映射回显示像素`() {
        // 显示区域 1440×1600 被降采样成 720×800 图片
        val transform = ViewportTransform(
            renderWidth = 1920,
            renderHeight = 1600,
            displayWidth = 1440,
            displayHeight = 1600,
            scale = 0.75f,
            offsetX = 0f,
            offsetY = 0f,
        )
        val point = transform.screenshotToRender(360f, 400f, 720, 800)
        assertNotNull(point)
        // 图片中心 → 显示 (720, 800) → 渲染 (960, 1066.667)
        assertEquals(960f, point!!.x, 0.01f)
        assertEquals(1066.667f, point.y, 0.05f)
        assertNull(transform.screenshotToRender(-1f, 0f, 720, 800))
        assertNull(transform.screenshotToRender(720f, 0f, 720, 800))
        assertNull(transform.screenshotToRender(0f, 0f, 0, 800))
        assertNull(transform.screenshotToRender(Float.NaN, 100f, 720, 800))
    }

    @Test
    fun `非法变换与尺寸被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            ViewportTransform(0, 1080, 720, 800, 1f, 0f, 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ViewportTransform(1920, 1080, 720, 800, 0f, 0f, 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ViewportTransform(1920, 1080, 720, 800, Float.NaN, 0f, 0f)
        }
    }

    @Test
    fun `截图采样不超过像素预算且保持宽高比`() {
        assertEquals(PixelSize(720, 800), ScreenshotSampler.sampleSize(720, 800))
        assertEquals(PixelSize(1440, 1600), ScreenshotSampler.sampleSize(1440, 1600))
        assertNull(ScreenshotSampler.sampleSize(0, 800))
        assertNull(ScreenshotSampler.sampleSize(720, -1))
        // 超过 8,294,400 像素的显示区域必须降采样
        val big = ScreenshotSampler.sampleSize(3840, 2880)
        assertNotNull(big)
        assertTrue(big!!.width.toLong() * big.height <= DesktopViewport.MAX_RENDER_PIXELS)
        assertEquals(3840f / 2880f, big.width.toFloat() / big.height, 0.01f)
        assertTrue(big.width < 3840 && big.height < 2880)
        // 自定义上限
        val small = ScreenshotSampler.sampleSize(2000, 1000, limit = 100_000)!!
        assertTrue(small.width.toLong() * small.height <= 100_000)
        assertEquals(2f, small.width.toFloat() / small.height, 0.02f)
    }

    @Test
    fun `贴边取整后的统一缩放仍让截图坐标单调映射到渲染区`() {
        // 720×800 卡片、1920×1080@100%：渲染缓冲 1920×2133，统一缩放取到刚好铺满高度（≈0.3750586），
        // 比旧的 720/1920 略大 0.00006，用来消除 roundToInt 在底部留下的半像素缝隙。
        val layout = BrowserViewportLayoutPlanner.plan(DesktopViewport.DEFAULT, 720, 800, 2f)!!
        val t = layout.transform
        assertTrue("贴边后的 FIT_WIDTH 应覆盖整个显示区", layout.isEdgeToEdge())
        assertEquals(1920, t.renderWidth)
        assertEquals(2133, t.renderHeight)
        assertEquals(0f, t.offsetX, 0f)
        assertEquals(0f, t.offsetY, 0f)

        // 屏幕四角与中心都映射到渲染区内，方向不变；与旧比例 0.375 的坐标差小于 0.5 像素。
        val topLeft = t.screenshotToRender(0f, 0f, 720, 800)!!
        assertEquals(0f, topLeft.x, 0.001f)
        assertEquals(0f, topLeft.y, 0.001f)
        val bottomRight = t.screenshotToRender(719f, 799f, 720, 800)!!
        assertTrue("x=${bottomRight.x}", bottomRight.x > 1916f && bottomRight.x < 1920f)
        assertTrue("y=${bottomRight.y}", bottomRight.y > 2129f && bottomRight.y < 2133f)
        assertEquals(719f / 0.375f, bottomRight.x, 0.5f)
        assertEquals(799f / 0.375f, bottomRight.y, 0.5f)
        val center = t.screenshotToRender(360f, 400f, 720, 800)!!
        assertEquals(360f / t.scale, center.x, 0.001f)
        assertEquals(400f / t.scale, center.y, 0.001f)
        // 正向映射与截图→渲染严格互为反函数，Agent 点击与截图共用同一坐标空间。
        assertEquals(360f, t.displayX(center.x), 0.001f)
        assertEquals(400f, t.displayY(center.y), 0.001f)
        assertEquals(719f, t.displayX(bottomRight.x), 0.05f)
        assertEquals(799f, t.displayY(bottomRight.y), 0.05f)
        assertTrue("底边内容必须落在渲染缓冲内", t.containsRender(bottomRight.x, bottomRight.y))
        // 越界保护与旧语义一致。
        assertNull(t.screenshotToRender(720f, 0f, 720, 800))
        assertNull(t.screenshotToRender(0f, 800f, 720, 800))
    }
}
