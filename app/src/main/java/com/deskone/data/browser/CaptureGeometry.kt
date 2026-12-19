package com.deskone.data.browser

import org.json.JSONObject

/** 局部截图区域：完整可见卡片截图像素坐标系（左上角原点）中的整数矩形。 */
data class ScreenshotRegion(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * 一次截图的纯逻辑计划。
 *
 * 坐标系约定：区域参数 [region] 始终相对于“整张可见卡片截图”采样后的像素尺寸 [fullWidth]×[fullHeight]；
 * 实际返回的图片只包含该区域，尺寸为 [imageWidth]×[imageHeight]，其左上角在完整截图中的位置是
 * ([originX], [originY])。[region] 为 null 时整张返回，[imageWidth]/[imageHeight] 与完整截图相同。
 */
data class CapturePlan(
    val fullWidth: Int,
    val fullHeight: Int,
    val region: ScreenshotRegion? = null,
) {
    init {
        require(fullWidth > 0 && fullHeight > 0) { "截图尺寸无效" }
        if (region != null) {
            require(region.x >= 0 && region.y >= 0) { "region.x 和 region.y 不能小于 0" }
            require(region.width > 0 && region.height > 0) { "region.width 和 region.height 必须大于 0" }
            require(
                region.x.toLong() + region.width <= fullWidth && region.y.toLong() + region.height <= fullHeight,
            ) {
                "截图区域超出范围：region(${region.x}, ${region.y}, ${region.width}, ${region.height}) " +
                    "超出当前截图 ${fullWidth}×${fullHeight}"
            }
        }
    }

    val cropped: Boolean get() = region != null
    val originX: Int get() = region?.x ?: 0
    val originY: Int get() = region?.y ?: 0
    val imageWidth: Int get() = region?.width ?: fullWidth
    val imageHeight: Int get() = region?.height ?: fullHeight

    /**
     * 最近一张返回截图的像素坐标 → 完整截图坐标。
     * 整张截图时原样返回；局部截图时加回裁剪原点；超出返回图像范围或非有限值返回 null。
     */
    fun toFullImage(x: Float, y: Float): ViewportPoint? {
        if (!x.isFinite() || !y.isFinite()) return null
        if (x < 0f || y < 0f || x >= imageWidth.toFloat() || y >= imageHeight.toFloat()) return null
        return ViewportPoint(x + originX, y + originY)
    }

    /**
     * 按最近一张截图坐标（局部截图为裁剪图像素）点击 → WebView 渲染坐标。
     * 先还原到完整截图坐标，再沿用整张截图的显示换算以及留白/越界拒绝规则。
     */
    fun toRender(x: Float, y: Float, transform: ViewportTransform): ViewportPoint? {
        val full = toFullImage(x, y) ?: return null
        return transform.screenshotToRender(full.x, full.y, fullWidth, fullHeight)
    }

    /**
     * 截图时 Canvas 的纯数值映射：先减去裁剪原点（输出像素），再按完整截图的采样比例缩放显示坐标，
     * 最后叠加视口的偏移与原生缩放。整张截图的平移量为 0，与旧实现完全一致。
     */
    fun drawTransform(transform: ViewportTransform): CaptureDrawTransform = CaptureDrawTransform(
        shiftX = -originX.toFloat(),
        shiftY = -originY.toFloat(),
        sampleScaleX = fullWidth.toFloat() / transform.displayWidth.toFloat(),
        sampleScaleY = fullHeight.toFloat() / transform.displayHeight.toFloat(),
        displayOffsetX = transform.offsetX,
        displayOffsetY = transform.offsetY,
        renderScale = transform.scale,
    )
}

/**
 * Canvas 绘制截图时的纯数值映射，顺序与 BrowserPilot 中的 Canvas 调用一致：
 * 渲染坐标 → 乘 [renderScale] 加 [displayOffsetX]/[displayOffsetY] 得显示坐标
 * → 乘 [sampleScaleX]/[sampleScaleY] 得完整截图像素 → 加 [shiftX]/[shiftY] 得返回图像像素。
 */
data class CaptureDrawTransform(
    val shiftX: Float,
    val shiftY: Float,
    val sampleScaleX: Float,
    val sampleScaleY: Float,
    val displayOffsetX: Float,
    val displayOffsetY: Float,
    val renderScale: Float,
) {
    fun outputX(renderX: Float): Float = (renderX * renderScale + displayOffsetX) * sampleScaleX + shiftX
    fun outputY(renderY: Float): Float = (renderY * renderScale + displayOffsetY) * sampleScaleY + shiftY
}

/** 内置浏览器截图的区域校验、参数解析与 meta 构造（纯逻辑，无 Android 依赖，可直接 JVM 单测）。 */
object BrowserCaptureGeometry {
    /**
     * 根据浏览器显示区与可选区域生成截图计划。
     * 区域坐标相对于整张截图（先按 ScreenshotSampler 采样后的像素尺寸）；区域为空返回整张截图计划；
     * 区域非法或越界抛出 IllegalArgumentException，消息可直接回给 Agent。
     */
    fun plan(
        displayWidth: Int,
        displayHeight: Int,
        region: ScreenshotRegion?,
        limit: Int = DesktopViewport.MAX_RENDER_PIXELS,
    ): CapturePlan {
        val full = ScreenshotSampler.sampleSize(displayWidth, displayHeight, limit)
            ?: throw IllegalArgumentException("截图尺寸无效")
        if (region == null) return CapturePlan(full.width, full.height, null)
        if (region.x < 0 || region.y < 0) throw IllegalArgumentException("region.x 和 region.y 不能小于 0")
        if (region.width <= 0 || region.height <= 0) {
            throw IllegalArgumentException("region.width 和 region.height 必须大于 0")
        }
        if (region.x.toLong() + region.width > full.width || region.y.toLong() + region.height > full.height) {
            throw IllegalArgumentException(
                "截图区域超出范围：region(${region.x}, ${region.y}, ${region.width}, ${region.height}) " +
                    "超出当前截图 ${full.width}×${full.height}",
            )
        }
        return CapturePlan(full.width, full.height, region)
    }

    /** 解析 screenshot 参数里的可选 region 对象；未提供返回 null，格式或基础范围非法抛出 IllegalArgumentException。 */
    fun parseArgsRegion(args: JSONObject): ScreenshotRegion? {
        if (!args.has("region") || args.isNull("region")) return null
        val json = args.optJSONObject("region")
            ?: throw IllegalArgumentException("region 必须是包含 x、y、width、height 的对象")
        val x = strictInt(json, "x")
        val y = strictInt(json, "y")
        val width = strictInt(json, "width")
        val height = strictInt(json, "height")
        if (x < 0 || y < 0) throw IllegalArgumentException("region.x 和 region.y 不能小于 0")
        if (width <= 0 || height <= 0) throw IllegalArgumentException("region.width 和 region.height 必须大于 0")
        return ScreenshotRegion(x, y, width, height)
    }

    /** 构造回传 Agent 的截图 meta；整张截图字段与旧版完全一致，局部截图追加 region 与完整截图尺寸。 */
    fun meta(plan: CapturePlan, coordinateVersion: Int, viewport: JSONObject): JSONObject {
        val meta = JSONObject()
            .put("kind", "screenshot")
            .put("imageWidth", plan.imageWidth)
            .put("imageHeight", plan.imageHeight)
            .put("coordinateVersion", coordinateVersion)
            .put("coordinateSpace", "screenshot-pixels")
        plan.region?.let { region ->
            meta.put(
                "region",
                JSONObject()
                    .put("x", region.x)
                    .put("y", region.y)
                    .put("width", region.width)
                    .put("height", region.height),
            )
            meta.put("fullImageWidth", plan.fullWidth)
            meta.put("fullImageHeight", plan.fullHeight)
        }
        return meta.put("viewport", viewport)
    }

    /** 宽松读取已保存 meta 里的 region 对象（聊天回传解析用）；字段缺失或不是整数返回 null。 */
    fun regionOrNull(json: JSONObject?): ScreenshotRegion? {
        if (json == null) return null
        val x = integral(json.opt("x")) ?: return null
        val y = integral(json.opt("y")) ?: return null
        val width = integral(json.opt("width")) ?: return null
        val height = integral(json.opt("height")) ?: return null
        if (x < 0 || y < 0 || width <= 0 || height <= 0) return null
        return ScreenshotRegion(x, y, width, height)
    }

    private fun strictInt(json: JSONObject, name: String): Int {
        if (!json.has(name) || json.isNull(name)) throw IllegalArgumentException("region.$name 必须是整数")
        return integral(json.opt(name)) ?: throw IllegalArgumentException("region.$name 必须是整数")
    }

    /** 只接受范围内的整数值（Number 且无小数部分），字符串、布尔、缺失均为 null。 */
    private fun integral(raw: Any?): Int? = when (raw) {
        is Int -> raw
        is Long -> if (raw >= Int.MIN_VALUE.toLong() && raw <= Int.MAX_VALUE.toLong()) raw.toInt() else null
        is Short -> raw.toInt()
        is Byte -> raw.toInt()
        is Number -> {
            val value = raw.toDouble()
            if (value.isFinite() && value == Math.floor(value) &&
                value >= Int.MIN_VALUE.toDouble() && value <= Int.MAX_VALUE.toDouble()
            ) value.toInt() else null
        }
        else -> null
    }
}
