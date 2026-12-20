package com.mio.data.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

/**
 * 一条成功的内置浏览器截图（整张或局部），供聊天界面展示。
 *
 * [png] 是 App 自己截取并编码的 PNG 字节；[width]/[height] 是这张返回图像的实际像素尺寸。
 * [region] 非空表示局部截图：其坐标位于完整可见卡片截图 [fullWidth]×[fullHeight] 的像素坐标系，
 * 返回图像的左上角即区域原点。整张截图时 [region] 为 null，[fullWidth]/[fullHeight] 等于 [width]/[height]。
 */
class BrowserCapture(
    val id: String,
    val threadId: String,
    val png: ByteArray,
    val width: Int,
    val height: Int,
    val fullWidth: Int,
    val fullHeight: Int,
    val region: ScreenshotRegion?,
    val coordinateVersion: Int,
    val createdAt: Long,
    val toolId: String? = null,
) {
    val isRegion: Boolean get() = region != null
    val sizeBytes: Int get() = png.size
}

/**
 * App 侧进程内浏览器截图存储：BrowserRequests 在每次成功 screenshot 后写入，聊天界面按 threadId 读取。
 *
 * 生命周期：仅保存在内存中，不落盘；App 进程重建后清空。容量按“单会话张数 + 全部会话总字节数”双重限制，
 * 超限时从最旧的截图开始淘汰；线程被删除时由 BrowserRequests 按当前线程列表清理（[retainThreads]），
 * 也可以显式调用 [clearThread]/[clearAll]。写入失败（非法数据或超限）返回 null，不抛异常。
 */
class BrowserCaptureStore(
    private val maxPerThread: Int = DEFAULT_MAX_PER_THREAD,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    private val maxCaptureBytes: Int = DEFAULT_MAX_CAPTURE_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    init {
        require(maxPerThread > 0) { "单会话截图上限必须大于 0" }
        require(maxTotalBytes > 0) { "截图总容量上限必须大于 0" }
        require(maxCaptureBytes > 0) { "单张截图字节上限必须大于 0" }
    }

    private val lock = Any()
    private val sequence = AtomicLong(0)
    private val _captures = MutableStateFlow<Map<String, List<BrowserCapture>>>(emptyMap())

    /**
     * threadId → 该会话的成功截图，按时间从旧到新排列；每次写入/淘汰/清理都会发出新的 Map。
     * 聊天界面可直接 collect 后按当前 threadId 取列表。
     */
    val captures: StateFlow<Map<String, List<BrowserCapture>>> = _captures.asStateFlow()

    /** 指定会话的截图（从旧到新）；无记录返回空列表。 */
    fun forThread(threadId: String): List<BrowserCapture> = _captures.value[threadId].orEmpty()

    /** 该会话最近一张截图；无记录返回 null。 */
    fun latest(threadId: String): BrowserCapture? = _captures.value[threadId]?.lastOrNull()

    /** 按 id 查找指定会话的截图。 */
    fun find(threadId: String, captureId: String): BrowserCapture? =
        _captures.value[threadId]?.firstOrNull { it.id == captureId }

    /** 当前保存的截图总字节数（诊断/测试用）。 */
    val totalBytes: Long
        get() = synchronized(lock) { totalBytesOf(_captures.value) }

    /**
     * 写入一张 PNG 截图。threadId 为空、尺寸非法、区域与图像不一致、超过单张/总容量上限时返回 null；
     * 成功时返回新记录，并可能淘汰该会话或其它会话最旧的截图。
     */
    fun record(
        threadId: String,
        png: ByteArray,
        width: Int,
        height: Int,
        fullWidth: Int = width,
        fullHeight: Int = height,
        region: ScreenshotRegion? = null,
        coordinateVersion: Int = 0,
        timestamp: Long = clock(),
        toolId: String? = null,
    ): BrowserCapture? {
        if (threadId.isBlank() || png.isEmpty()) return null
        if (width <= 0 || height <= 0 || fullWidth < width || fullHeight < height) return null
        if (region != null) {
            if (region.x < 0 || region.y < 0 || region.width != width || region.height != height) return null
            if (region.x.toLong() + region.width > fullWidth || region.y.toLong() + region.height > fullHeight) return null
        } else if (fullWidth != width || fullHeight != height) {
            return null
        }
        if (png.size > maxCaptureBytes) return null
        // 单张就超过总预算时没有保留余地，直接跳过，保证内存上限不被突破。
        if (png.size.toLong() > maxTotalBytes) return null
        synchronized(lock) {
            val id = "browser-capture-" + sequence.incrementAndGet().toString().padStart(12, '0')
            val capture = BrowserCapture(
                id = id,
                threadId = threadId,
                png = png,
                width = width,
                height = height,
                fullWidth = fullWidth,
                fullHeight = fullHeight,
                region = region,
                coordinateVersion = coordinateVersion,
                createdAt = timestamp, toolId = toolId,
            )
            val next = _captures.value.toMutableMap()
            next[threadId] = (next[threadId].orEmpty() + capture).takeLast(maxPerThread)
            evictOverBudget(next)
            _captures.value = next
            return capture
        }
    }

    /**
     * 解析 BrowserPilot 的成功截图回复（{"image": base64 PNG, "meta": {...}}）并写入。
     * 回复没有 image 时返回 null；base64/PNG 损坏、缺少可识别宽高或超过容量时同样返回 null，不抛异常。
     * 宽高以 PNG 头中的实际尺寸为准；局部截图的 region 必须与图像宽高一致且位于完整截图内，
     * 否则按普通整张截图保存（只影响展示标注，不影响图片本身）。
     */
    fun recordReply(threadId: String, reply: JSONObject, timestamp: Long = clock(), toolId: String? = null): BrowserCapture? {
        return try {
            val image = reply.optString("image", "")
            if (image.isBlank()) return null
            val png = Base64.getMimeDecoder().decode(image)
            val size = decodePngSize(png) ?: return null
            val meta = reply.optJSONObject("meta")
            val region = BrowserCaptureGeometry.regionOrNull(meta?.optJSONObject("region"))
            var fullWidth = size.width
            var fullHeight = size.height
            var storedRegion: ScreenshotRegion? = null
            if (region != null && region.width == size.width && region.height == size.height) {
                val fw = numberOrNull(meta, "fullImageWidth")
                val fh = numberOrNull(meta, "fullImageHeight")
                if (fw != null && fh != null && fw >= size.width && fh >= size.height &&
                    region.x.toLong() + region.width <= fw && region.y.toLong() + region.height <= fh
                ) {
                    storedRegion = region
                    fullWidth = fw
                    fullHeight = fh
                }
            }
            val version = numberOrNull(meta, "coordinateVersion") ?: 0
            record(
                threadId = threadId,
                png = png,
                width = size.width,
                height = size.height,
                fullWidth = fullWidth,
                fullHeight = fullHeight,
                region = storedRegion,
                coordinateVersion = version,
                timestamp = timestamp, toolId = toolId,
            )
        } catch (_: Exception) {
            null
        }
    }

    /** 清除单个会话的全部截图（例如会话被删除或需要释放内存时）。 */
    fun clearThread(threadId: String) {
        synchronized(lock) {
            if (_captures.value.containsKey(threadId)) _captures.value = _captures.value - threadId
        }
    }

    /** 清除所有会话的截图。 */
    fun clearAll() {
        synchronized(lock) {
            if (_captures.value.isNotEmpty()) _captures.value = emptyMap()
        }
    }

    /** 只保留仍存在的会话截图；BrowserRequests.validate 会按当前线程列表调用，清理已消失线程的截图。 */
    fun retainThreads(existing: Set<String>) {
        synchronized(lock) {
            val current = _captures.value
            if (current.keys.all { it in existing }) return
            _captures.value = current.filterKeys { it in existing }
        }
    }

    private fun evictOverBudget(all: MutableMap<String, List<BrowserCapture>>) {
        while (totalBytesOf(all) > maxTotalBytes) {
            val oldest = all.entries
                .flatMap { entry -> entry.value.map { entry.key to it } }
                .minWithOrNull(compareBy<Pair<String, BrowserCapture>> { it.second.createdAt }.thenBy { it.second.id })
                ?: break
            val remaining = all[oldest.first].orEmpty().filterNot { it.id == oldest.second.id }
            if (remaining.isEmpty()) all.remove(oldest.first) else all[oldest.first] = remaining
        }
    }

    private fun totalBytesOf(all: Map<String, List<BrowserCapture>>): Long =
        all.values.sumOf { list -> list.sumOf { it.sizeBytes.toLong() } }

    private fun numberOrNull(json: JSONObject?, name: String): Int? {
        if (json == null || !json.has(name) || json.isNull(name)) return null
        val raw = json.opt(name) as? Number ?: return null
        val value = raw.toDouble()
        if (!value.isFinite() || value != Math.floor(value) ||
            value < Int.MIN_VALUE.toDouble() || value > Int.MAX_VALUE.toDouble()
        ) return null
        return value.toInt()
    }

    /** 读取 PNG 签名与 IHDR 中的宽高；不是合法 PNG 头时返回 null。 */
    private fun decodePngSize(png: ByteArray): PixelSize? {
        if (png.size < 24) return null
        for (i in PNG_SIGNATURE.indices) if (png[i] != PNG_SIGNATURE[i]) return null
        val width = readInt(png, 16)
        val height = readInt(png, 20)
        if (width <= 0 || height <= 0) return null
        return PixelSize(width, height)
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    companion object {
        /** 每个会话最多保留的截图张数。 */
        const val DEFAULT_MAX_PER_THREAD = 8

        /** 单张 PNG 的字节上限（超过则跳过保存，不突破内存预算）。 */
        const val DEFAULT_MAX_CAPTURE_BYTES = 12 * 1024 * 1024

        /** 所有会话截图的合计字节上限；超限时从最旧的截图开始淘汰。 */
        const val DEFAULT_MAX_TOTAL_BYTES = 48L * 1024 * 1024

        private val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
    }
}
