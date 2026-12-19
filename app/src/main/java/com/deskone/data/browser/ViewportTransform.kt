package com.deskone.data.browser

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 纯坐标点，避免把 Android PointF 带进可单测的视口逻辑。 */
data class ViewportPoint(val x: Float, val y: Float)

/** 纯像素尺寸。 */
data class PixelSize(val width: Int, val height: Int)

/**
 * 显示坐标（卡片可见区域，物理像素，左上角原点）与 WebView 渲染坐标（WebView 本地像素）之间的唯一变换。
 *
 * 约定：WebView 作为原生子视图按 [renderWidth]×[renderHeight] 像素布局，再以 (0,0) 为枢轴
 * 缩放 [scale] 并平移 ([offsetX],[offsetY])；Android ViewGroup 原生分发事件时用同一矩阵做一次逆变换。
 * 公式：renderX = (displayX - offsetX) / scale，renderY = (displayY - offsetY) / scale。
 */
data class ViewportTransform(
    val renderWidth: Int,
    val renderHeight: Int,
    val displayWidth: Int,
    val displayHeight: Int,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
) {
    init {
        require(renderWidth > 0 && renderHeight > 0) { "渲染尺寸必须为正" }
        require(displayWidth > 0 && displayHeight > 0) { "显示尺寸必须为正" }
        require(scale.isFinite() && scale > 0f) { "适配比例必须为正" }
        require(offsetX.isFinite() && offsetY.isFinite()) { "偏移必须是有限值" }
    }

    fun renderX(displayX: Float): Float = (displayX - offsetX) / scale

    fun renderY(displayY: Float): Float = (displayY - offsetY) / scale

    fun displayX(renderX: Float): Float = renderX * scale + offsetX

    fun displayY(renderY: Float): Float = renderY * scale + offsetY

    fun containsDisplay(x: Float, y: Float): Boolean =
        x >= 0f && y >= 0f && x < displayWidth.toFloat() && y < displayHeight.toFloat()

    fun containsRender(x: Float, y: Float): Boolean =
        x >= 0f && y >= 0f && x < renderWidth.toFloat() && y < renderHeight.toFloat()

    /**
     * 截图坐标（左上角原点，尺寸 [imageWidth]×[imageHeight]）→ WebView 渲染坐标。
     * 截图覆盖完整可见卡片；落在留白、越界或渲染区之外时返回 null，不产生点击。
     */
    fun screenshotToRender(x: Float, y: Float, imageWidth: Int, imageHeight: Int): ViewportPoint? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        if (!x.isFinite() || !y.isFinite()) return null
        if (x < 0f || y < 0f || x >= imageWidth.toFloat() || y >= imageHeight.toFloat()) return null
        val displayX = x * displayWidth.toFloat() / imageWidth.toFloat()
        val displayY = y * displayHeight.toFloat() / imageHeight.toFloat()
        if (!containsDisplay(displayX, displayY)) return null
        val renderX = renderX(displayX)
        val renderY = renderY(displayY)
        if (!containsRender(renderX, renderY)) return null
        return ViewportPoint(renderX, renderY)
    }
}

/** 截图采样计划：保证位图像素数不超过预算，超出时等比降低采样。 */
object ScreenshotSampler {
    fun sampleSize(displayWidth: Int, displayHeight: Int, limit: Int = DesktopViewport.MAX_RENDER_PIXELS): PixelSize? {
        if (displayWidth <= 0 || displayHeight <= 0 || limit <= 0) return null
        if (displayWidth.toLong() * displayHeight <= limit) return PixelSize(displayWidth, displayHeight)
        val factor = sqrt(limit.toDouble() / (displayWidth.toDouble() * displayHeight.toDouble()))
        var width = floor(displayWidth * factor).toInt().coerceAtLeast(1)
        var height = floor(displayHeight * factor).toInt().coerceAtLeast(1)
        // 向下取整后仍可能因浮点误差略超预算，必要时继续收缩。
        while (width.toLong() * height > limit) {
            if (width >= height && width > 1) width-- else if (height > 1) height-- else break
        }
        return PixelSize(width, height)
    }
}

/**
 * 一次完整视口布局的纯逻辑结果。
 * [initialScalePercent] 是交给 WebView.setInitialScale 的整数百分比（100% 表示 1 CSS 像素映射为 1 渲染像素）；
 * [expectedCssWidth]/[expectedCssHeight] 是理想页面布局视口，实际值以网页 window.innerWidth/innerHeight 为准。
 */
data class ViewportLayout(
    val settings: DesktopViewport,
    val transform: ViewportTransform,
    val initialScalePercent: Int,
    val expectedCssWidth: Double,
    val expectedCssHeight: Double,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val version: Int = 0,
) {
    /** 参与坐标版本判断的签名：显示→渲染映射或页面缩放任一变化都会让旧截图坐标失效。 */
    fun coordinateSignature(): String = buildString {
        append(transform.renderWidth).append('x').append(transform.renderHeight)
        append('@').append(transform.displayWidth).append('x').append(transform.displayHeight)
        append(" s=").append(transform.scale)
        append(" o=").append(transform.offsetX).append(',').append(transform.offsetY)
        append(" p=").append(initialScalePercent)
    }

    /**
     * 内容是否从显示区左上角开始并铺满整个显示区（无留白、无居中、无平移；FIT_WIDTH 贴边回归用）。
     * 允许 [tolerance] 像素的浮点误差。FIT_CONTAIN 的居中留白、ACTUAL_SIZE 平移后的偏移、
     * 或卡片大于渲染缓冲时的居中，都返回 false；恰好同比例填满或实际尺寸缓冲本身大于卡片时返回 true。
     */
    fun isEdgeToEdge(tolerance: Float = 0.01f): Boolean {
        val t = transform
        return abs(t.offsetX) <= tolerance && abs(t.offsetY) <= tolerance &&
            t.displayX(t.renderWidth.toFloat()) >= t.displayWidth - tolerance &&
            t.displayY(t.renderHeight.toFloat()) >= t.displayHeight - tolerance
    }
}

/** 坐标版本：布局签名变化时递增，旧截图坐标随之失效。 */
class CoordinateVersionTracker {
    private var lastSignature: String? = null

    var version: Int = 0
        private set

    fun update(layout: ViewportLayout): Int {
        val signature = layout.coordinateSignature()
        if (signature != lastSignature) {
            lastSignature = signature
            version += 1
        }
        return version
    }

    fun reset() {
        lastSignature = null
        version = 0
    }
}

/**
 * 视口布局计算器（纯逻辑，无 Android 依赖，可在 JVM 单测直接验证）。
 *
 * 坐标体系：CSS 布局像素（网页视口）→ 渲染像素（WebView 缓冲）→ 显示像素（卡片可见区域）。
 * WebView.setInitialScale(P) 的语义是 P% = 每个 CSS 像素对应的渲染像素数 × 100（与设备密度无关）。
 *
 * - 桌面模式（desktop=true）下，100% 缩放时每个 CSS 像素映射 1 个渲染像素，页面按桌面分辨率宽度布局：
 *   cssW = width / zoom。渲染缓冲宽度至少为 width（卡片比桌面更宽时取卡片像素宽，避免放大模糊），
 *   FIT_WIDTH 的渲染高度按卡片宽高比动态计算，使内容正好填满卡片高度；取整造成的半像素误差由统一缩放兜底，
 *   保证渲染区完整覆盖显示区（无留白细缝）。FIT_CONTAIN 与 ACTUAL_SIZE 的居中、留白和平移语义不变。
 * - 移动模式（desktop=false）下，100% 缩放时每个 CSS 像素映射 density 个渲染像素（即 1 CSS 像素 = 1dp），
 *   页面按 width/density 的自然 CSS 宽度布局。
 * - 页面缩放只改变初始缩放（CSS 视口宽度 = 桌面宽度 / 缩放），窗口适配只改变渲染缓冲与原生缩放，
 *   两者互不干扰。
 */
object BrowserViewportLayoutPlanner {
    fun plan(
        settings: DesktopViewport,
        displayWidth: Int,
        displayHeight: Int,
        density: Float,
        panX: Float = 0f,
        panY: Float = 0f,
    ): ViewportLayout? {
        if (displayWidth <= 0 || displayHeight <= 0) return null
        if (!density.isFinite() || density <= 0f) return null
        val dw = displayWidth.toDouble()
        val dh = displayHeight.toDouble()
        val width = settings.width.toDouble()
        val height = settings.height.toDouble()
        val zoom = settings.zoom / 100.0
        val cssScale = if (settings.desktop) 1.0 else density.toDouble()
        val limit = DesktopViewport.MAX_RENDER_PIXELS.toDouble()

        // 第一步：按显示方式求目标渲染缓冲形状（尚未按整数初始缩放取整）。
        val targetWidth: Double
        val targetHeight: Double
        when (settings.fitMode) {
            BrowserFitMode.FIT_WIDTH -> {
                val desiredWidth = max(width, dw)
                var w = desiredWidth
                var h = desiredWidth * dh / dw
                if (w * h > limit) {
                    val factor = sqrt(limit / (w * h))
                    w *= factor
                    h *= factor
                }
                targetWidth = w
                targetHeight = h
            }
            BrowserFitMode.FIT_CONTAIN, BrowserFitMode.ACTUAL_SIZE -> {
                val area = width * height
                val factor = if (area > limit) sqrt(limit / area) else 1.0
                targetWidth = width * factor
                targetHeight = height * factor
            }
        }

        // 第二步：WebView.setInitialScale 只接受整数百分比。先取整 P，再反推渲染宽度，
        // 让真实 CSS 视口宽度尽量贴近 width / zoom（误差远小于 1 像素的比例）。
        val rawPercent = 100.0 * targetWidth * zoom * cssScale / width
        val maxPercent = (500.0 * density).roundToInt().coerceAtLeast(1)
        val initialScale = rawPercent.roundToInt().coerceIn(1, maxPercent)
        var renderWidth = (width * initialScale / (100.0 * zoom * cssScale)).roundToInt().coerceAtLeast(1)

        // 第三步：由实际渲染宽度推导渲染高度、原生缩放与偏移。
        var renderHeight: Int
        var scale: Float
        var offsetX: Float
        var offsetY: Float
        var outPanX = 0f
        var outPanY = 0f
        when (settings.fitMode) {
            BrowserFitMode.FIT_WIDTH -> {
                val widthScale = dw.toFloat() / renderWidth.toFloat()
                renderHeight = (dh / widthScale.toDouble()).roundToInt().coerceAtLeast(1)
                // 贴边：宽度适配是主约束；高度按 roundToInt 取整可能少算半个像素，底部会露出宿主底色细缝。
                // 此时把统一缩放抬到刚好铺满高度（横向通常只多出不到 1px、极端宽扁窗格约 2px，由宿主裁剪），
                // 保证页面四边完整覆盖显示区、不留底色细缝。
                scale = max(widthScale, dh.toFloat() / renderHeight.toFloat())
                offsetX = 0f
                offsetY = 0f
            }
            BrowserFitMode.FIT_CONTAIN -> {
                renderHeight = (renderWidth * targetHeight / targetWidth).roundToInt().coerceAtLeast(1)
                scale = min(dw / renderWidth, dh / renderHeight).toFloat()
                offsetX = ((dw - renderWidth * scale) / 2.0).toFloat()
                offsetY = ((dh - renderHeight * scale) / 2.0).toFloat()
            }
            BrowserFitMode.ACTUAL_SIZE -> {
                renderHeight = (renderWidth * targetHeight / targetWidth).roundToInt().coerceAtLeast(1)
                scale = 1f
                val maxPanX = max(0, renderWidth - displayWidth).toFloat()
                val maxPanY = max(0, renderHeight - displayHeight).toFloat()
                outPanX = panX.coerceIn(0f, maxPanX)
                outPanY = panY.coerceIn(0f, maxPanY)
                offsetX = if (renderWidth <= displayWidth) (displayWidth - renderWidth) / 2f else -outPanX
                offsetY = if (renderHeight <= displayHeight) (displayHeight - renderHeight) / 2f else -outPanY
            }
        }

        // 第四步：防御性像素预算收敛（整数取整可能让面积略超预算）。
        if (renderWidth.toLong() * renderHeight > DesktopViewport.MAX_RENDER_PIXELS) {
            val factor = sqrt(limit / (renderWidth.toDouble() * renderHeight.toDouble()))
            renderWidth = floor(renderWidth * factor).toInt().coerceAtLeast(1)
            renderHeight = floor(renderHeight * factor).toInt().coerceAtLeast(1)
            while (renderWidth.toLong() * renderHeight > DesktopViewport.MAX_RENDER_PIXELS && renderHeight > 1) renderHeight--
            when (settings.fitMode) {
                BrowserFitMode.FIT_WIDTH -> {
                    // 与第三步一致：宽度适配为主，统一缩放钳到同时铺满高度，避免底部留缝。
                    scale = max(dw.toFloat() / renderWidth.toFloat(), dh.toFloat() / renderHeight.toFloat())
                    offsetX = 0f
                    offsetY = 0f
                }
                BrowserFitMode.FIT_CONTAIN -> {
                    scale = min(dw / renderWidth, dh / renderHeight).toFloat()
                    offsetX = ((dw - renderWidth * scale) / 2.0).toFloat()
                    offsetY = ((dh - renderHeight * scale) / 2.0).toFloat()
                }
                BrowserFitMode.ACTUAL_SIZE -> {
                    outPanX = outPanX.coerceIn(0f, max(0, renderWidth - displayWidth).toFloat())
                    outPanY = outPanY.coerceIn(0f, max(0, renderHeight - displayHeight).toFloat())
                    offsetX = if (renderWidth <= displayWidth) (displayWidth - renderWidth) / 2f else -outPanX
                    offsetY = if (renderHeight <= displayHeight) (displayHeight - renderHeight) / 2f else -outPanY
                }
            }
        }

        val transform = ViewportTransform(
            renderWidth = renderWidth,
            renderHeight = renderHeight,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
        )
        return ViewportLayout(
            settings = settings,
            transform = transform,
            initialScalePercent = initialScale,
            expectedCssWidth = renderWidth * 100.0 / initialScale,
            expectedCssHeight = renderHeight * 100.0 / initialScale,
            panX = outPanX,
            panY = outPanY,
        )
    }
}
