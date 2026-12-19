package com.deskone.data.browser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureGeometryTest {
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
    fun `未指定区域时保持整张截图与原坐标映射`() {
        val plan = BrowserCaptureGeometry.plan(720, 800, null)
        assertFalse(plan.cropped)
        assertEquals(720, plan.fullWidth)
        assertEquals(800, plan.fullHeight)
        assertEquals(720, plan.imageWidth)
        assertEquals(800, plan.imageHeight)
        assertEquals(0, plan.originX)
        assertEquals(0, plan.originY)
        val point = requireNotNull(plan.toRender(360f, 400f, fitWidth))
        // 与旧版 transform.screenshotToRender 完全一致：中心 → 渲染 (960, 1066.67)
        val direct = requireNotNull(fitWidth.screenshotToRender(360f, 400f, 720, 800))
        assertEquals(960f, point.x, 0.01f)
        assertEquals(1066.667f, point.y, 0.05f)
        assertEquals(direct.x, point.x, 0.0001f)
        assertEquals(direct.y, point.y, 0.0001f)
        assertNull(plan.toRender(720f, 0f, fitWidth))
        assertNull(plan.toRender(0f, 800f, fitWidth))
    }

    @Test
    fun `局部截图把裁剪原点加回完整截图坐标后再换算点击`() {
        val plan = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(100, 50, 300, 200))
        assertTrue(plan.cropped)
        assertEquals(300, plan.imageWidth)
        assertEquals(200, plan.imageHeight)
        assertEquals(100, plan.originX)
        assertEquals(50, plan.originY)
        assertEquals(720, plan.fullWidth)
        assertEquals(800, plan.fullHeight)

        // 裁剪图 (0,0) → 完整截图 (100,50) → 显示 (100,50) → 渲染
        val topLeft = requireNotNull(plan.toRender(0f, 0f, fitWidth))
        assertEquals(100f / 0.375f, topLeft.x, 0.01f)
        assertEquals(50f / 0.375f, topLeft.y, 0.01f)
        // 裁剪图中心 (150,100) → 完整截图 (250,150)
        val center = requireNotNull(plan.toRender(150f, 100f, fitWidth))
        assertEquals(250f / 0.375f, center.x, 0.01f)
        assertEquals(150f / 0.375f, center.y, 0.01f)
        // 与整张截图下直接点击完整坐标 (250,150) 等价
        val direct = fitWidth.screenshotToRender(250f, 150f, 720, 800)!!
        assertEquals(direct.x, center.x, 0.0001f)
        assertEquals(direct.y, center.y, 0.0001f)
        // 裁剪图右下角像素仍可点击
        val bottomRight = requireNotNull(plan.toRender(299f, 199f, fitWidth))
        assertEquals(399f / 0.375f, bottomRight.x, 0.01f)
        assertEquals(249f / 0.375f, bottomRight.y, 0.01f)

        // 裁剪图坐标 → 完整截图坐标
        assertEquals(ViewportPoint(100f, 50f), plan.toFullImage(0f, 0f))
        assertEquals(ViewportPoint(399.5f, 249.5f), plan.toFullImage(299.5f, 199.5f))
        // 越界/非有限值拒绝
        assertNull(plan.toFullImage(-1f, 0f))
        assertNull(plan.toFullImage(0f, -1f))
        assertNull(plan.toFullImage(300f, 100f))
        assertNull(plan.toFullImage(150f, 200f))
        assertNull(plan.toFullImage(Float.NaN, 100f))
        assertNull(plan.toRender(-1f, 0f, fitWidth))
        assertNull(plan.toRender(0f, -1f, fitWidth))
        assertNull(plan.toRender(300f, 100f, fitWidth))
        assertNull(plan.toRender(150f, 200f, fitWidth))
    }

    @Test
    fun `局部截图落到留白区时仍不产生点击`() {
        // 完整显示：1920×1080 放进 720×800，scale=0.375，上下各留白 197.5
        val contain = ViewportTransform(
            renderWidth = 1920,
            renderHeight = 1080,
            displayWidth = 720,
            displayHeight = 800,
            scale = 0.375f,
            offsetX = 0f,
            offsetY = 197.5f,
        )
        // 只截顶部留白：整块区域都不可点击
        val whitespace = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(0, 0, 720, 150))
        assertNull(whitespace.toRender(360f, 100f, contain))
        // 跨入内容区：裁剪图 y=50 对应完整截图 y=200（刚进入内容区 2.5 显示像素）
        val crossing = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(0, 150, 720, 200))
        val content = requireNotNull(crossing.toRender(360f, 50f, contain))
        assertEquals(960f, content.x, 0.05f)
        assertEquals((200f - 197.5f) / 0.375f, content.y, 0.05f)
        // 裁剪图 y=40 对应完整截图 y=190，仍在留白区
        assertNull(crossing.toRender(360f, 40f, contain))
    }

    @Test
    fun `局部截图范围非法或越界时拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(0, 0, 0, 10))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(0, 0, 10, 0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(-1, 0, 10, 10))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(0, -1, 10, 10))
        }
        val error = assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(621, 700, 100, 100))
        }
        assertTrue(error.message!!.contains("超出当前截图 720×800"))
        assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(0, 701, 100, 100))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(0, 800, ScreenshotRegion(0, 0, 10, 10))
        }
        // 右下角刚好贴合完整截图边界是合法区域
        val edge = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(620, 700, 100, 100))
        assertEquals(100, edge.imageWidth)
        assertEquals(100, edge.imageHeight)
        assertNotNull(edge.toRender(99f, 99f, fitWidth))
        // 直接构造非法计划同样被拒绝
        assertThrows(IllegalArgumentException::class.java) {
            CapturePlan(720, 800, ScreenshotRegion(700, 0, 100, 10))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CapturePlan(0, 800)
        }
    }

    @Test
    fun `下采样后的整张截图坐标仍是区域参数的参考系`() {
        // 显示 1440×1600，把采样上限设为 720×800 后整张截图被等比降采样为 720×800。
        val limit = 720 * 800
        val plan = BrowserCaptureGeometry.plan(1440, 1600, ScreenshotRegion(360, 400, 360, 400), limit = limit)
        assertEquals(720, plan.fullWidth)
        assertEquals(800, plan.fullHeight)
        assertEquals(360, plan.imageWidth)
        assertEquals(400, plan.imageHeight)
        assertEquals(360, plan.originX)
        assertEquals(400, plan.originY)
        val transform = ViewportTransform(
            renderWidth = 1920,
            renderHeight = 1600,
            displayWidth = 1440,
            displayHeight = 1600,
            scale = 0.75f,
            offsetX = 0f,
            offsetY = 0f,
        )
        // 裁剪图 (0,0) → 完整截图 (360,400) → 显示 (720,800) → 渲染 (960, 1066.67)
        val point = requireNotNull(plan.toRender(0f, 0f, transform))
        assertEquals(960f, point.x, 0.05f)
        assertEquals(1066.67f, point.y, 0.1f)
        // 区域参数以采样后的整张截图（720×800）为准，超出即拒绝
        val error = assertThrows(IllegalArgumentException::class.java) {
            BrowserCaptureGeometry.plan(1440, 1600, ScreenshotRegion(500, 0, 300, 100), limit = limit)
        }
        assertTrue(error.message!!.contains("720×800"))
    }

    @Test
    fun `裁剪绘制映射与完整截图逐像素对齐`() {
        val full = BrowserCaptureGeometry.plan(720, 800, null)
        val crop = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(100, 50, 300, 200))
        val fullDraw = full.drawTransform(fitWidth)
        val cropDraw = crop.drawTransform(fitWidth)
        // 整张：平移为 0，渲染 (960, 1066.667) → 输出像素 (360, 400)
        assertEquals(0f, fullDraw.shiftX, 0.0001f)
        assertEquals(0f, fullDraw.shiftY, 0.0001f)
        assertEquals(0f, fullDraw.outputX(0f), 0.001f)
        assertEquals(360f, fullDraw.outputX(960f), 0.01f)
        assertEquals(400f, fullDraw.outputY(1066.667f), 0.01f)
        // 局部：同一渲染点画到裁剪位图时，输出坐标恰好等于整张输出减去区域原点
        for ((renderX, renderY) in listOf(0f to 0f, 500f to 700f, 960f to 1066.667f, 1917f to 2130f)) {
            assertEquals(fullDraw.outputX(renderX) - 100f, cropDraw.outputX(renderX), 0.01f)
            assertEquals(fullDraw.outputY(renderY) - 50f, cropDraw.outputY(renderY), 0.01f)
        }
        // 裁剪图像素 → 点击换算渲染坐标 → 绘制映射回到同一裁剪图像素（互为逆映射）
        val render = requireNotNull(crop.toRender(150f, 100f, fitWidth))
        assertEquals(150f, cropDraw.outputX(render.x), 0.01f)
        assertEquals(100f, cropDraw.outputY(render.y), 0.01f)
        // 区域左上角位于裁剪位图原点 (0,0)
        val origin = requireNotNull(crop.toRender(0f, 0f, fitWidth))
        assertEquals(0f, cropDraw.outputX(origin.x), 0.01f)
        assertEquals(0f, cropDraw.outputY(origin.y), 0.01f)
    }

    @Test
    fun `整张截图 meta 保持原字段且局部截图附带区域信息`() {
        val viewport = JSONObject().put("displayWidth", 720).put("displayHeight", 800)
        val fullMeta = BrowserCaptureGeometry.meta(BrowserCaptureGeometry.plan(720, 800, null), 5, viewport)
        assertEquals(6, fullMeta.length())
        assertEquals("screenshot", fullMeta.getString("kind"))
        assertEquals(720, fullMeta.getInt("imageWidth"))
        assertEquals(800, fullMeta.getInt("imageHeight"))
        assertEquals(5, fullMeta.getInt("coordinateVersion"))
        assertEquals("screenshot-pixels", fullMeta.getString("coordinateSpace"))
        assertFalse(fullMeta.has("region"))
        assertFalse(fullMeta.has("fullImageWidth"))
        assertFalse(fullMeta.has("fullImageHeight"))
        assertEquals(720, fullMeta.getJSONObject("viewport").getInt("displayWidth"))

        val regionPlan = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(100, 50, 300, 200))
        val regionMeta = BrowserCaptureGeometry.meta(regionPlan, 7, viewport)
        assertEquals(9, regionMeta.length())
        assertEquals(300, regionMeta.getInt("imageWidth"))
        assertEquals(200, regionMeta.getInt("imageHeight"))
        assertEquals(7, regionMeta.getInt("coordinateVersion"))
        val region = regionMeta.getJSONObject("region")
        assertEquals(100, region.getInt("x"))
        assertEquals(50, region.getInt("y"))
        assertEquals(300, region.getInt("width"))
        assertEquals(200, region.getInt("height"))
        assertEquals(720, regionMeta.getInt("fullImageWidth"))
        assertEquals(800, regionMeta.getInt("fullImageHeight"))
        assertEquals(720, regionMeta.getJSONObject("viewport").getInt("displayWidth"))
    }

    @Test
    fun `截图参数解析 region 并给出明确错误`() {
        assertNull(BrowserCaptureGeometry.parseArgsRegion(JSONObject("{\"action\":\"screenshot\"}")))
        assertNull(BrowserCaptureGeometry.parseArgsRegion(JSONObject("{\"action\":\"screenshot\",\"region\":null}")))
        val parsed = BrowserCaptureGeometry.parseArgsRegion(
            JSONObject("{\"action\":\"screenshot\",\"region\":{\"x\":100,\"y\":50,\"width\":300,\"height\":200}}"),
        )
        assertEquals(ScreenshotRegion(100, 50, 300, 200), parsed)

        fun fails(args: String, keyword: String) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                BrowserCaptureGeometry.parseArgsRegion(JSONObject(args))
            }
            assertTrue(error.message!!, error.message!!.contains(keyword))
        }
        fails("{\"region\":[]}", "region")
        fails("{\"region\":{\"x\":0,\"y\":0,\"width\":10}}", "region.height")
        fails("{\"region\":{\"x\":\"0\",\"y\":0,\"width\":10,\"height\":10}}", "region.x")
        fails("{\"region\":{\"x\":0,\"y\":0,\"width\":1.5,\"height\":10}}", "region.width")
        fails("{\"region\":{\"x\":-1,\"y\":0,\"width\":10,\"height\":10}}", "region.x")
        fails("{\"region\":{\"x\":0,\"y\":-1,\"width\":10,\"height\":10}}", "region.x")
        fails("{\"region\":{\"x\":0,\"y\":0,\"width\":0,\"height\":10}}", "region.width")
        fails("{\"region\":{\"x\":0,\"y\":0,\"width\":10,\"height\":0}}", "region.width")
    }
}
