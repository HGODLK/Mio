package com.deskone.data.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ViewportLayoutPlannerTest {
    private fun plan(
        width: Int = 1920,
        height: Int = 1080,
        zoom: Int = 100,
        fitMode: BrowserFitMode = BrowserFitMode.FIT_WIDTH,
        desktop: Boolean = true,
        displayWidth: Int = 720,
        displayHeight: Int = 800,
        density: Float = 2f,
        panX: Float = 0f,
        panY: Float = 0f,
    ): ViewportLayout {
        val layout = BrowserViewportLayoutPlanner.plan(
            DesktopViewport(width, height, zoom, fitMode, desktop),
            displayWidth, displayHeight, density, panX, panY,
        )
        assertNotNull(layout)
        return layout!!
    }

    @Test
    fun `默认适应宽度固定 1920 桌面宽并按卡片高度动态计算渲染高度`() {
        // 任务书示例：卡片 720×800，桌面宽 1920 → 适配比例 0.375，渲染高度 800/0.375≈2133
        val layout = plan(displayWidth = 720, displayHeight = 800, density = 2f)
        val t = layout.transform
        assertEquals(1920, t.renderWidth)
        assertEquals(2133, t.renderHeight)
        assertEquals(0.375f, t.scale, 0.0001f)
        assertEquals(0f, t.offsetX, 0.001f)
        assertEquals(0f, t.offsetY, 0.001f)
        assertEquals(100, layout.initialScalePercent)
        assertEquals(1920.0, layout.expectedCssWidth, 0.01)
        assertEquals(2133.0, layout.expectedCssHeight, 0.01)
        assertEquals(720, t.displayWidth)
        assertEquals(800, t.displayHeight)
    }

    @Test
    fun `桌面模式页面缩放只改变 CSS 视口而窗口适配比例与渲染缓冲不变`() {
        val base = plan(zoom = 100)
        val expected = mapOf(
            50 to (3840.0 to 4266.0),
            25 to (7680.0 to 8532.0),
            75 to (2560.0 to 2844.0),
            200 to (960.0 to 1066.5),
        )
        expected.forEach { (zoom, css) ->
            val layout = plan(zoom = zoom)
            // 渲染缓冲与原生缩放保持稳定，旧布局不会因缩放重算尺寸
            assertEquals(1920, layout.transform.renderWidth)
            assertEquals(2133, layout.transform.renderHeight)
            assertEquals(0.375f, layout.transform.scale, 0.0001f)
            assertEquals(zoom, layout.initialScalePercent)
            assertEquals(css.first, layout.expectedCssWidth, 0.6)
            assertEquals(css.second, layout.expectedCssHeight, 0.6)
        }
        // 100% 与 25% 渲染尺寸相同，仅初始缩放不同
        assertEquals(base.transform.renderWidth, plan(zoom = 25).transform.renderWidth)
        assertEquals(base.transform.renderHeight, plan(zoom = 25).transform.renderHeight)
        assertEquals(25, plan(zoom = 25).initialScalePercent)
    }

    @Test
    fun `验收分辨率组合下 CSS 视口与缩放目标一致`() {
        // 1920×1080@100%、@50%、@25%，1366×768@100%，2560×1440@75%
        val cases = listOf(
            Triple(1920 to 1080, 100, 1920.0),
            Triple(1920 to 1080, 50, 3840.0),
            Triple(1920 to 1080, 25, 7680.0),
            Triple(1366 to 768, 100, 1366.0),
            Triple(2560 to 1440, 75, 2560.0 / 0.75),
        )
        val displays = listOf(720 to 800, 1400 to 1500, 2400 to 1100)
        val densities = listOf(1f, 2f, 2.75f)
        for ((resolution, zoom, targetCss) in cases) {
            for ((dw, dh) in displays) {
                for (density in densities) {
                    val layout = plan(
                        width = resolution.first, height = resolution.second, zoom = zoom,
                        displayWidth = dw, displayHeight = dh, density = density,
                    )
                    val t = layout.transform
                    assertTrue("render ${t.renderWidth}x${t.renderHeight}", t.renderWidth > 0 && t.renderHeight > 0)
                    assertTrue(t.renderWidth.toLong() * t.renderHeight <= DesktopViewport.MAX_RENDER_PIXELS)
                    assertTrue(t.scale > 0f)
                    // 期望 CSS 宽度 = 请求桌面宽度 / 页面缩放（整数初始缩放取整后误差很小）
                    assertTrue(
                        "css=${layout.expectedCssWidth} target=$targetCss res=$resolution zoom=$zoom dw=$dw",
                        abs(layout.expectedCssWidth - targetCss) <= targetCss * 0.01,
                    )
                    // FIT_WIDTH 下渲染区必须完整覆盖卡片四边（不能留缝）；为消除 roundToInt 的半像素误差，
                    // 统一缩放会抬到刚好铺满高度或宽度，另一方向最多多出不足 1px 并交给宿主裁剪。
                    val coverW = t.renderWidth * t.scale
                    val coverH = t.renderHeight * t.scale
                    assertTrue("coverW=$coverW dw=$dw", coverW >= dw - 0.001f && coverW <= dw + 1f)
                    assertTrue("coverH=$coverH dh=$dh", coverH >= dh - 0.001f && coverH <= dh + 1f)
                    assertTrue("$resolution@$zoom ${dw}x$dh", layout.isEdgeToEdge())
                }
            }
        }
    }

    @Test
    fun `卡片比桌面更宽时按像素一比一显示避免放大模糊`() {
        // 卡片 2400×1400 像素，桌面宽 1920：渲染缓冲取卡片宽度 2400，原生缩放 1
        val layout = plan(displayWidth = 2400, displayHeight = 1400, density = 2f)
        val t = layout.transform
        assertEquals(2400, t.renderWidth)
        assertEquals(1400, t.renderHeight)
        assertEquals(1f, t.scale, 0.0001f)
        assertEquals(125, layout.initialScalePercent)
        assertEquals(1920.0, layout.expectedCssWidth, 0.01)
        assertEquals(1120.0, layout.expectedCssHeight, 0.01)
    }

    @Test
    fun `完整显示模式按所选分辨率等比缩放并居中留白`() {
        // 720×800 卡片显示 1920×1080：宽受限，0.375，上下各留白 197.5
        val tall = plan(fitMode = BrowserFitMode.FIT_CONTAIN, displayWidth = 720, displayHeight = 800)
        assertEquals(1920, tall.transform.renderWidth)
        assertEquals(1080, tall.transform.renderHeight)
        assertEquals(0.375f, tall.transform.scale, 0.0001f)
        assertEquals(0f, tall.transform.offsetX, 0.001f)
        assertEquals(197.5f, tall.transform.offsetY, 0.001f)
        assertEquals(100, tall.initialScalePercent)
        assertEquals(1920.0, tall.expectedCssWidth, 0.01)
        assertEquals(1080.0, tall.expectedCssHeight, 0.01)

        // 1600×900 正好 16:9：无留白
        val wide = plan(fitMode = BrowserFitMode.FIT_CONTAIN, displayWidth = 1600, displayHeight = 900)
        assertEquals(0.8333333f, wide.transform.scale, 0.0001f)
        assertEquals(0f, wide.transform.offsetX, 0.05f)
        assertEquals(0f, wide.transform.offsetY, 0.05f)

        // 400×800 窄卡片：高受限？宽受限（400/1920 更小），左右无留白、上下大面积留白
        val narrow = plan(fitMode = BrowserFitMode.FIT_CONTAIN, displayWidth = 400, displayHeight = 800)
        assertEquals(0.20833333f, narrow.transform.scale, 0.0001f)
        assertEquals(0f, narrow.transform.offsetX, 0.05f)
        assertEquals((800 - 1080 * narrow.transform.scale) / 2f, narrow.transform.offsetY, 0.05f)
        assertEquals(225f, narrow.transform.renderHeight * narrow.transform.scale, 0.6f)

        // 完整显示 + 75% 缩放：桌面窗口仍完整显示，但内部 CSS 视口变为 2560×1440
        val zoomed = plan(fitMode = BrowserFitMode.FIT_CONTAIN, zoom = 75, displayWidth = 720, displayHeight = 800)
        assertEquals(1920, zoomed.transform.renderWidth)
        assertEquals(1080, zoomed.transform.renderHeight)
        assertEquals(0.375f, zoomed.transform.scale, 0.0001f)
        assertEquals(75, zoomed.initialScalePercent)
        assertEquals(2560.0, zoomed.expectedCssWidth, 0.01)
        assertEquals(1440.0, zoomed.expectedCssHeight, 0.01)
    }

    @Test
    fun `实际尺寸模式一比一渲染并允许平移超出窗口的部分`() {
        // 卡片 720×800 小于 1920×1080 渲染缓冲
        val start = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800)
        assertEquals(1920, start.transform.renderWidth)
        assertEquals(1080, start.transform.renderHeight)
        assertEquals(1f, start.transform.scale, 0.0001f)
        assertEquals(0f, start.transform.offsetX, 0.001f)
        assertEquals(0f, start.transform.offsetY, 0.001f)
        assertEquals(0f, start.panX, 0.001f)
        assertEquals(0f, start.panY, 0.001f)
        assertEquals(1920.0, start.expectedCssWidth, 0.01)

        // 平移到右下角
        val end = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800, panX = 1200f, panY = 280f)
        assertEquals(-1200f, end.transform.offsetX, 0.001f)
        assertEquals(-280f, end.transform.offsetY, 0.001f)
        assertEquals(1200f, end.panX, 0.001f)
        assertEquals(280f, end.panY, 0.001f)
        // 平移后的可见区右下角正好是渲染缓冲右下角
        assertEquals(720f, end.transform.displayX(1920f), 0.01f)
        assertEquals(800f, end.transform.displayY(1080f), 0.01f)

        // 越界平移被夹到有效范围
        val clamped = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800, panX = 99999f, panY = 99999f)
        assertEquals(1200f, clamped.panX, 0.001f)
        assertEquals(280f, clamped.panY, 0.001f)
        assertEquals(-1200f, clamped.transform.offsetX, 0.001f)
        assertEquals(-280f, clamped.transform.offsetY, 0.001f)
        val negative = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800, panX = -50f, panY = -50f)
        assertEquals(0f, negative.panX, 0.001f)
        assertEquals(0f, negative.panY, 0.001f)

        // 卡片大于渲染缓冲时居中显示且不保留平移
        val centered = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 2400, displayHeight = 1400, panX = 500f, panY = 300f)
        assertEquals(240f, centered.transform.offsetX, 0.001f)
        assertEquals(160f, centered.transform.offsetY, 0.001f)
        assertEquals(0f, centered.panX, 0.001f)
        assertEquals(0f, centered.panY, 0.001f)

        // 实际尺寸 + 75%：CSS 视口变为 2560×1440，但渲染缓冲仍是 1920×1080 像素
        val zoomed = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, zoom = 75)
        assertEquals(1920, zoomed.transform.renderWidth)
        assertEquals(1080, zoomed.transform.renderHeight)
        assertEquals(1f, zoomed.transform.scale, 0.0001f)
        assertEquals(75, zoomed.initialScalePercent)
        assertEquals(2560.0, zoomed.expectedCssWidth, 0.01)
        assertEquals(1440.0, zoomed.expectedCssHeight, 0.01)
    }

    @Test
    fun `超大桌面分辨率在像素预算内自动降低采样`() {
        // 3840×2160 桌面在 1400×1500 卡片里按适应宽度本应需要 ≈3840×4114 ≈1580 万像素，超出预算
        val layout = plan(width = 3840, height = 2160, displayWidth = 1400, displayHeight = 1500, density = 2f)
        val t = layout.transform
        assertTrue(t.renderWidth.toLong() * t.renderHeight <= DesktopViewport.MAX_RENDER_PIXELS)
        assertTrue(t.renderWidth < 3840)
        // 仍需保持 3840 CSS 宽与卡片宽高比
        assertEquals(3840.0, layout.expectedCssWidth, 4.0)
        assertEquals(1500.0 * 3840.0 / 1400.0, layout.expectedCssHeight, 8.0)
        assertEquals(1400f, t.renderWidth * t.scale, 0.6f)
        assertEquals(1500f, t.renderHeight * t.scale, 0.6f)
    }

    @Test
    fun `移动版模式以 CSS 像素等于 dp 布局并支持缩放`() {
        // density=2 时 100% 缩放下 1920 渲染像素对应 960 CSS 像素（=dp）
        val contain = plan(fitMode = BrowserFitMode.FIT_CONTAIN, desktop = false, density = 2f)
        assertEquals(200, contain.initialScalePercent)
        assertEquals(960.0, contain.expectedCssWidth, 0.01)
        assertEquals(540.0, contain.expectedCssHeight, 0.01)
        assertEquals(0.375f, contain.transform.scale, 0.0001f)

        val fitWidth = plan(desktop = false, density = 2f)
        assertEquals(1920, fitWidth.transform.renderWidth)
        assertEquals(2133, fitWidth.transform.renderHeight)
        assertEquals(200, fitWidth.initialScalePercent)
        assertEquals(960.0, fitWidth.expectedCssWidth, 0.01)

        val zoomed = plan(fitMode = BrowserFitMode.FIT_CONTAIN, desktop = false, zoom = 50, density = 2.75f)
        // 移动模式下 50% 缩放：CSS 视口为 W / (density × 0.5)
        assertEquals(1920.0 / (2.75 * 0.5), zoomed.expectedCssWidth, 1.0)
    }

    @Test
    fun `零尺寸或非法密度不产生布局`() {
        val settings = DesktopViewport.DEFAULT
        assertNull(BrowserViewportLayoutPlanner.plan(settings, 0, 800, 2f))
        assertNull(BrowserViewportLayoutPlanner.plan(settings, 720, 0, 2f))
        assertNull(BrowserViewportLayoutPlanner.plan(settings, 720, 800, 0f))
        assertNull(BrowserViewportLayoutPlanner.plan(settings, 720, 800, Float.NaN))
    }

    @Test
    fun `所有预设分辨率与缩放档位在各模式下均不超预算`() {
        val displays = listOf(720 to 800, 1400 to 1500, 2400 to 1100, 600 to 320)
        for ((w, h) in DesktopViewport.RESOLUTION_PRESETS) {
            for (zoom in DesktopViewport.ZOOM_PRESETS) {
                for (mode in BrowserFitMode.entries) {
                    for ((dw, dh) in displays) {
                        val layout = BrowserViewportLayoutPlanner.plan(DesktopViewport(w, h, zoom, mode), dw, dh, 2.75f)
                        assertNotNull(layout)
                        val t = layout!!.transform
                        assertTrue("${w}x$h@$zoom $mode ${dw}x$dh -> ${t.renderWidth}x${t.renderHeight}",
                            t.renderWidth.toLong() * t.renderHeight <= DesktopViewport.MAX_RENDER_PIXELS)
                        assertTrue(t.scale > 0f)
                        assertTrue(layout.initialScalePercent in 1..(500 * 2.75f).toInt())
                    }
                }
            }
        }
    }

    @Test
    fun `坐标版本在布局或缩放变化时递增而在相同布局下稳定`() {
        val tracker = CoordinateVersionTracker()
        val a = plan(displayWidth = 720, displayHeight = 800)
        val a2 = plan(displayWidth = 720, displayHeight = 800)
        val v1 = tracker.update(a)
        assertEquals(1, v1)
        assertEquals(v1, tracker.update(a.copy(version = 99)))
        assertEquals(v1, tracker.update(a2))
        // 页面缩放变化：映射的初始缩放变了，旧截图坐标失效
        val zoomed = plan(zoom = 50)
        val v2 = tracker.update(zoomed)
        assertEquals(2, v2)
        assertTrue(zoomed.coordinateSignature() != a.coordinateSignature())
        // 窗口尺寸变化（拖动分隔线）
        val resized = plan(displayWidth = 900, displayHeight = 700)
        assertEquals(3, tracker.update(resized))
        // 显示方式变化
        val contain = plan(fitMode = BrowserFitMode.FIT_CONTAIN)
        assertEquals(4, tracker.update(contain))
        // 同一模式下只有平移变化也递增
        val actualA = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800, panX = 0f)
        val v5 = tracker.update(actualA)
        val actualB = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800, panX = 100f)
        assertEquals(v5 + 1, tracker.update(actualB))
        // 再次更新相同平移不重复递增
        assertEquals(v5 + 1, tracker.update(actualB))
        tracker.reset()
        assertEquals(1, tracker.update(actualB))
    }

    @Test
    fun `布局版本号写入后不影响坐标签名`() {
        val base = plan()
        assertEquals(base.coordinateSignature(), base.copy(version = 7).coordinateSignature())
        assertEquals(3, base.copy(version = 3).version)
    }

    @Test
    fun `适应宽度四边覆盖显示区且不留底色细缝`() {
        // 覆盖全部预设分辨率、缩放档位、常见窗格尺寸（含比桌面更宽/更窄、横宽/竖长）与密度：
        // FIT_WIDTH 的偏移必须恒为 0，渲染区在宽高两个方向都必须不小于显示区，不允许 roundToInt 留下缝隙。
        val displays = listOf(
            320 to 520, 480 to 700, 600 to 1000, 720 to 800, 900 to 900,
            1080 to 1400, 1400 to 1500, 1920 to 1080, 2400 to 1100, 2560 to 900,
        )
        for ((w, h) in DesktopViewport.RESOLUTION_PRESETS) {
            for (zoom in DesktopViewport.ZOOM_PRESETS) {
                for ((dw, dh) in displays) {
                    for (density in listOf(1f, 2f, 2.75f)) {
                        val layout = plan(width = w, height = h, zoom = zoom, displayWidth = dw, displayHeight = dh, density = density)
                        val t = layout.transform
                        val label = "${w}x$h@$zoom ${dw}x$dh density=$density -> ${t.renderWidth}x${t.renderHeight} scale=${t.scale}"
                        assertEquals(label, 0f, t.offsetX, 0f)
                        assertEquals(label, 0f, t.offsetY, 0f)
                        val coverW = t.renderWidth * t.scale
                        val coverH = t.renderHeight * t.scale
                        assertTrue("$label coverW=$coverW", coverW >= dw - 0.01f)
                        assertTrue("$label coverW=$coverW", coverW <= dw + 3f)
                        assertTrue("$label coverH=$coverH", coverH >= dh - 0.01f)
                        assertTrue("$label coverH=$coverH", coverH <= dh + 1f)
                        assertTrue(label, layout.isEdgeToEdge())
                    }
                }
            }
        }
    }

    @Test
    fun `完整显示与实际尺寸保留留白和居中语义不被贴边逻辑改变`() {
        // 完整显示：用户主动选择，上下留白必须保留。
        val contain = plan(fitMode = BrowserFitMode.FIT_CONTAIN, displayWidth = 720, displayHeight = 800)
        assertEquals(0f, contain.transform.offsetX, 0.001f)
        assertEquals(197.5f, contain.transform.offsetY, 0.001f)
        assertFalse("完整显示的留白不应被贴边逻辑填满", contain.isEdgeToEdge())
        // 卡片刻意取 16:9 时完整显示本来就铺满，这是分辨率与窗格恰好同比例，不是被拉伸。
        assertTrue(plan(fitMode = BrowserFitMode.FIT_CONTAIN, displayWidth = 1600, displayHeight = 900).isEdgeToEdge())

        // 实际尺寸：比例固定 1，超出部分平移查看。
        val actual = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800)
        assertEquals(1f, actual.transform.scale, 0.0001f)
        assertEquals(0f, actual.transform.offsetX, 0.001f)
        assertEquals(0f, actual.transform.offsetY, 0.001f)
        // 此时渲染缓冲 1920×1080 本身就比 720×800 卡片大，内容从左上角铺满卡片，只是超出部分要平移查看。
        assertTrue(actual.isEdgeToEdge())
        val panned = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 720, displayHeight = 800, panX = 1200f, panY = 280f)
        assertEquals(-1200f, panned.transform.offsetX, 0.001f)
        assertEquals(-280f, panned.transform.offsetY, 0.001f)
        assertEquals(1f, panned.transform.scale, 0.0001f)
        assertFalse("平移后内容不再从显示区左上角开始", panned.isEdgeToEdge())
        // 卡片比渲染缓冲更大时实际尺寸居中显示，不强行放大铺满。
        val centered = plan(fitMode = BrowserFitMode.ACTUAL_SIZE, displayWidth = 2400, displayHeight = 1400)
        assertEquals(240f, centered.transform.offsetX, 0.001f)
        assertEquals(160f, centered.transform.offsetY, 0.001f)
        assertFalse(centered.isEdgeToEdge())
    }
}
