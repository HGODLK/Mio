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
}
