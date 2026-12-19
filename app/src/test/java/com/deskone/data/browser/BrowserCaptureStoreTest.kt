package com.deskone.data.browser

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class BrowserCaptureStoreTest {
    /** 构造一段最小 PNG 头（签名 + IHDR 宽高）；存储只读取头部宽高，不要求完整图像数据。 */
    private fun pngBytes(width: Int, height: Int, extra: Int = 0): ByteArray {
        val bytes = ByteArray(24 + extra)
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(bytes, 0)
        "IHDR".toByteArray(Charsets.US_ASCII).copyInto(bytes, 12)
        putInt(bytes, 16, width)
        putInt(bytes, 20, height)
        return bytes
    }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun reply(png: ByteArray, meta: JSONObject? = null): JSONObject {
        val json = JSONObject().put("image", Base64.getEncoder().encodeToString(png))
        if (meta != null) json.put("meta", meta)
        return json
    }

    @Test
    fun `整张截图回复按 threadId 保存 PNG 宽高时间与坐标版本`() {
        val store = BrowserCaptureStore(clock = { 1234L })
        val png = pngBytes(720, 800, extra = 8)
        val meta = BrowserCaptureGeometry.meta(BrowserCaptureGeometry.plan(720, 800, null), 5, JSONObject())
        val capture = requireNotNull(store.recordReply("thread-a", reply(png, meta)))
        assertEquals("thread-a", capture.threadId)
        assertArrayEquals(png, capture.png)
        assertEquals(720, capture.width)
        assertEquals(800, capture.height)
        assertEquals(720, capture.fullWidth)
        assertEquals(800, capture.fullHeight)
        assertNull(capture.region)
        assertFalse(capture.isRegion)
        assertEquals(5, capture.coordinateVersion)
        assertEquals(1234L, capture.createdAt)
        assertEquals(png.size, capture.sizeBytes)
        assertEquals(listOf(capture), store.forThread("thread-a"))
        assertEquals(capture, store.latest("thread-a"))
        assertEquals(capture, store.find("thread-a", capture.id))
        assertTrue(store.forThread("thread-b").isEmpty())
        assertNull(store.latest("thread-b"))
        assertEquals(mapOf("thread-a" to listOf(capture)), store.captures.value)
        assertEquals(png.size.toLong(), store.totalBytes)
    }

    @Test
    fun `局部截图回复额外保存裁剪区域与完整截图尺寸`() {
        val store = BrowserCaptureStore()
        val plan = BrowserCaptureGeometry.plan(720, 800, ScreenshotRegion(100, 50, 300, 200))
        val meta = BrowserCaptureGeometry.meta(plan, 9, JSONObject())
        val png = pngBytes(300, 200)
        val capture = requireNotNull(store.recordReply("thread-a", reply(png, meta), 2000L))
        assertTrue(capture.isRegion)
        assertEquals(ScreenshotRegion(100, 50, 300, 200), capture.region)
        assertEquals(300, capture.width)
        assertEquals(200, capture.height)
        assertEquals(720, capture.fullWidth)
        assertEquals(800, capture.fullHeight)
        assertEquals(9, capture.coordinateVersion)
        assertEquals(2000L, capture.createdAt)
        assertEquals("thread-a", capture.threadId)
    }

    @Test
    fun `没有 image 或数据损坏的回复被忽略且旧版无 meta 回复仍可保存`() {
        val store = BrowserCaptureStore()
        assertNull(store.recordReply("t", JSONObject().put("meta", JSONObject())))
        assertNull(store.recordReply("t", JSONObject().put("image", "not-base64!!!")))
        assertNull(store.recordReply("t", JSONObject().put("image", Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)))))
        assertNull(store.recordReply("t", JSONObject().put("image", Base64.getEncoder().encodeToString(ByteArray(24)))))
        assertTrue(store.captures.value.isEmpty())
        assertEquals(0L, store.totalBytes)

        // 旧版只有 image、没有 meta 的回复：宽高取自 PNG 头，坐标版本缺省为 0
        val legacy = pngBytes(40, 30)
        val capture = requireNotNull(store.recordReply("t", JSONObject().put("image", Base64.getEncoder().encodeToString(legacy))))
        assertEquals(40, capture.width)
        assertEquals(30, capture.height)
        assertEquals(40, capture.fullWidth)
        assertEquals(30, capture.fullHeight)
        assertNull(capture.region)
        assertEquals(0, capture.coordinateVersion)
        assertArrayEquals(legacy, capture.png)
    }

    @Test
    fun `meta 中区域信息与图像不一致时退回整张展示且不影响图片保存`() {
        val store = BrowserCaptureStore()
        val png = pngBytes(50, 10)
        // 区域越出完整截图（520+50 > 550）
        val outOfBounds = JSONObject()
            .put("region", JSONObject().put("x", 520).put("y", 0).put("width", 50).put("height", 10))
            .put("fullImageWidth", 550).put("fullImageHeight", 10)
        val first = requireNotNull(store.recordReply("t", reply(png, outOfBounds)))
        assertNull(first.region)
        assertEquals(50, first.width)
        assertEquals(50, first.fullWidth)
        assertEquals(10, first.fullHeight)
        // 区域宽高与返回图像实际尺寸不一致
        val mismatch = JSONObject()
            .put("region", JSONObject().put("x", 0).put("y", 0).put("width", 60).put("height", 10))
            .put("fullImageWidth", 600).put("fullImageHeight", 10)
        val second = requireNotNull(store.recordReply("t", reply(png, mismatch)))
        assertNull(second.region)
        assertEquals(50, second.width)
        // 图像宽度仍以 PNG 头为准，不信任 meta 中伪造的 imageWidth
        val lyingMeta = JSONObject().put("imageWidth", 999).put("imageHeight", 999)
        val third = requireNotNull(store.recordReply("t", reply(png, lyingMeta)))
        assertEquals(50, third.width)
        assertEquals(10, third.height)
        assertTrue(store.forThread("t").all { it.png.isNotEmpty() && it.region == null })
    }

    @Test
    fun `单会话超过张数上限时淘汰该会话最旧截图且不影响其它会话`() {
        val store = BrowserCaptureStore(maxPerThread = 3)
        val other = requireNotNull(store.record("other", ByteArray(10), 10, 10, timestamp = 100L))
        val captures = (1..5).map { index ->
            requireNotNull(store.record("t", ByteArray(10), 10, 10, timestamp = 1000L + index))
        }
        assertEquals(listOf(captures[2].id, captures[3].id, captures[4].id), store.forThread("t").map { it.id })
        assertEquals(listOf(other.id), store.forThread("other").map { it.id })
        assertEquals(4, store.captures.value.values.sumOf { it.size })
    }

    @Test
    fun `总字节超限时跨会话从最旧截图开始淘汰并遵守单张上限`() {
        val store = BrowserCaptureStore(maxPerThread = 10, maxTotalBytes = 200, maxCaptureBytes = 150)
        assertNull(store.record("t", ByteArray(151), 10, 10, timestamp = 1L))
        assertTrue(store.captures.value.isEmpty())
        // 单张超过总预算时即使未超过单张上限也直接跳过，保证内存上限不被突破
        val tight = BrowserCaptureStore(maxPerThread = 10, maxTotalBytes = 200, maxCaptureBytes = 250)
        assertNull(tight.record("t", ByteArray(201), 10, 10, timestamp = 1L))
        assertTrue(tight.captures.value.isEmpty())

        val a1 = requireNotNull(store.record("a", ByteArray(80), 10, 10, timestamp = 10L))
        val b1 = requireNotNull(store.record("b", ByteArray(80), 10, 10, timestamp = 20L))
        val a2 = requireNotNull(store.record("a", ByteArray(80), 10, 10, timestamp = 30L))
        // 3×80=240 > 200：淘汰最旧的 a1
        assertEquals(160L, store.totalBytes)
        assertEquals(listOf(a2.id), store.forThread("a").map { it.id })
        assertEquals(listOf(b1.id), store.forThread("b").map { it.id })
        assertFalse(store.forThread("a").any { it.id == a1.id })

        val c1 = requireNotNull(store.record("c", ByteArray(80), 10, 10, timestamp = 40L))
        // 继续写入淘汰 b1
        assertEquals(listOf(a2.id), store.forThread("a").map { it.id })
        assertEquals(listOf(c1.id), store.forThread("c").map { it.id })
        assertTrue(store.forThread("b").isEmpty())
        assertFalse(store.captures.value.containsKey("b"))

        val c2 = requireNotNull(store.record("c", ByteArray(80), 10, 10, timestamp = 50L))
        // 再写入淘汰 a2，空会话键同步移除
        assertTrue(store.forThread("a").isEmpty())
        assertFalse(store.captures.value.containsKey("a"))
        assertEquals(listOf(c1.id, c2.id), store.forThread("c").map { it.id })
        assertEquals(160L, store.totalBytes)

        // 同一时间戳按写入顺序稳定淘汰最旧一条
        val tie = BrowserCaptureStore(maxPerThread = 10, maxTotalBytes = 20, maxCaptureBytes = 20)
        val first = requireNotNull(tie.record("x", ByteArray(10), 10, 10, timestamp = 5L))
        val second = requireNotNull(tie.record("x", ByteArray(10), 10, 10, timestamp = 5L))
        val third = requireNotNull(tie.record("x", ByteArray(10), 10, 10, timestamp = 5L))
        assertEquals(listOf(second.id, third.id), tie.forThread("x").map { it.id })
        assertFalse(tie.forThread("x").any { it.id == first.id })
    }

    @Test
    fun `清理 API 按会话清除、保留存在会话并可清空全部`() {
        val store = BrowserCaptureStore()
        store.record("a", ByteArray(5), 10, 10, timestamp = 1L)
        val b = requireNotNull(store.record("b", ByteArray(5), 10, 10, timestamp = 2L))
        store.retainThreads(setOf("b", "c"))
        assertTrue(store.forThread("a").isEmpty())
        assertFalse(store.captures.value.containsKey("a"))
        assertEquals(listOf(b.id), store.forThread("b").map { it.id })
        store.clearThread("missing")
        assertEquals(listOf(b.id), store.forThread("b").map { it.id })
        store.clearThread("b")
        assertTrue(store.captures.value.isEmpty())
        assertEquals(0L, store.totalBytes)

        store.record("c", ByteArray(5), 10, 10, timestamp = 3L)
        store.clearAll()
        assertTrue(store.captures.value.isEmpty())
        assertEquals(0L, store.totalBytes)
    }

    @Test
    fun `非法记录参数被拒绝且不改变存储`() {
        val store = BrowserCaptureStore()
        assertNull(store.record("", ByteArray(4), 10, 10))
        assertNull(store.record("   ", ByteArray(4), 10, 10))
        assertNull(store.record("t", ByteArray(0), 10, 10))
        assertNull(store.record("t", ByteArray(4), 0, 10))
        assertNull(store.record("t", ByteArray(4), 10, 10, region = ScreenshotRegion(0, 0, 5, 10)))
        assertNull(store.record("t", ByteArray(4), 10, 10, fullWidth = 9, fullHeight = 10))
        assertNull(store.record("t", ByteArray(4), 10, 10, region = ScreenshotRegion(5, 0, 10, 10)))
        assertNull(store.record("t", ByteArray(4), 10, 10, fullWidth = 12, fullHeight = 10, region = ScreenshotRegion(5, 0, 10, 10)))
        assertTrue(store.captures.value.isEmpty())
        assertEquals(0L, store.totalBytes)

        // 合法边界：区域刚好贴合完整截图右下角
        val edge = requireNotNull(store.record("t", ByteArray(4), 10, 10, fullWidth = 10, fullHeight = 10, region = ScreenshotRegion(0, 0, 10, 10)))
        assertEquals(ScreenshotRegion(0, 0, 10, 10), edge.region)
        assertEquals(10, edge.fullWidth)
    }
}
