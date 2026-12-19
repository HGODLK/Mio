package com.deskone.data.browser

/**
 * 浏览器卡片的显示方式。只决定桌面窗口如何放进卡片，与页面缩放相互独立。
 * [wire] 是 Agent 协议使用的稳定字符串。
 */
enum class BrowserFitMode(val wire: String, val label: String, val description: String) {
    /** 固定桌面宽度，高度随浏览器卡片动态计算，纵向滚动。 */
    FIT_WIDTH("fit-width", "适应宽度", "固定桌面宽度，高度随卡片自动计算，可纵向滚动"),
    /** 按所选桌面分辨率等比完整显示，允许上下或左右留白。 */
    FIT_CONTAIN("fit-contain", "完整显示", "按所选分辨率等比完整显示，允许留白，适合截图与布局检查"),
    /** 按实际渲染像素显示，超出窗口的部分平移或滚动。 */
    ACTUAL_SIZE("actual-size", "实际尺寸", "按实际像素显示，超出窗口可拖动平移或滚动，适合检查细节");

    companion object {
        fun fromWire(raw: String?): BrowserFitMode? {
            val value = raw?.trim()?.lowercase().orEmpty()
            if (value.isEmpty()) return null
            return entries.firstOrNull { it.wire == value || it.name.lowercase() == value || it.name.lowercase().replace('_', '-') == value }
        }
    }
}

/**
 * 浏览器视口设置。
 *
 * [width]/[height] 是 100% 缩放下的桌面分辨率（桌面逻辑像素），[zoom] 是页面缩放百分比，
 * 二者相互独立：缩放 50% 时页面按 2 倍桌面宽度重新布局（更多内容），而不是把整个桌面缩小。
 * [fitMode] 只决定这个桌面窗口如何放进卡片；[desktop] 为 true 时使用桌面 Chrome UA 与固定桌面布局，
 * 为 false 时使用系统移动版 UA 与原生 CSS 像素（dp）布局。
 */
data class DesktopViewport(
    val width: Int = 1920,
    val height: Int = 1080,
    val zoom: Int = 100,
    val fitMode: BrowserFitMode = BrowserFitMode.FIT_WIDTH,
    val desktop: Boolean = true,
) {
    init {
        require(width in MIN_WIDTH..MAX_WIDTH) { "宽度范围为 $MIN_WIDTH～$MAX_WIDTH" }
        require(height in MIN_HEIGHT..MAX_HEIGHT) { "高度范围为 $MIN_HEIGHT～$MAX_HEIGHT" }
        require(width.toLong() * height <= MAX_RENDER_PIXELS) { "分辨率的像素总数不能超过 $MAX_RENDER_PIXELS" }
        require(zoom in MIN_ZOOM..MAX_ZOOM) { "缩放范围为 $MIN_ZOOM%～$MAX_ZOOM%" }
    }

    val resolutionLabel: String get() = "${width}×$height"

    fun withZoom(next: Int): DesktopViewport = copy(zoom = next.coerceIn(MIN_ZOOM, MAX_ZOOM))

    /** 按预设档位放大或缩小一档；[direction] 大于 0 放大，小于 0 缩小。 */
    fun stepZoom(direction: Int): DesktopViewport = withZoom(zoomStep(zoom, direction))

    companion object {
        const val MIN_WIDTH = 640
        const val MAX_WIDTH = 3840
        const val MIN_HEIGHT = 360
        const val MAX_HEIGHT = 2560
        const val MIN_ZOOM = 25
        const val MAX_ZOOM = 200
        const val MAX_RENDER_PIXELS = 8_294_400

        /** 默认桌面视口：1920×1080、100%、适应宽度、桌面 Chrome UA。 */
        val DEFAULT = DesktopViewport()

        /** 预设桌面分辨率。 */
        val RESOLUTION_PRESETS: List<Pair<Int, Int>> = listOf(
            1280 to 720,
            1366 to 768,
            1440 to 900,
            1600 to 900,
            1920 to 1080,
            2560 to 1440,
            3840 to 2160,
        )

        /** 页面缩放预设（百分比），覆盖 25%～200%。 */
        val ZOOM_PRESETS: List<Int> = listOf(25, 33, 40, 50, 60, 67, 75, 80, 90, 100, 110, 125, 150, 175, 200)

        fun isPresetResolution(width: Int, height: Int): Boolean = (width to height) in RESOLUTION_PRESETS

        fun zoomStep(current: Int, direction: Int): Int {
            val safe = current.coerceIn(MIN_ZOOM, MAX_ZOOM)
            if (direction == 0) return safe
            return if (direction > 0) {
                ZOOM_PRESETS.firstOrNull { it > safe } ?: MAX_ZOOM
            } else {
                ZOOM_PRESETS.lastOrNull { it < safe } ?: MIN_ZOOM
            }
        }

        /** 校验自定义分辨率；合法返回 null，否则返回可直接展示给用户的原因。 */
        fun validateResolution(width: Int?, height: Int?): String? {
            if (width == null || height == null) return "请输入宽和高"
            if (width !in MIN_WIDTH..MAX_WIDTH) return "宽度范围为 $MIN_WIDTH～$MAX_WIDTH"
            if (height !in MIN_HEIGHT..MAX_HEIGHT) return "高度范围为 $MIN_HEIGHT～$MAX_HEIGHT"
            if (width.toLong() * height > MAX_RENDER_PIXELS) return "总像素不能超过 $MAX_RENDER_PIXELS（例如 3840×2160）"
            return null
        }

        /** 从持久化设置恢复；旧版或损坏的数据回退到默认值，不影响已有登录会话。 */
        fun restore(
            width: Int,
            height: Int,
            zoom: Int,
            fitMode: String?,
            desktop: Boolean,
        ): DesktopViewport {
            val mode = BrowserFitMode.fromWire(fitMode) ?: BrowserFitMode.FIT_WIDTH
            return runCatching {
                DesktopViewport(width, height, zoom, mode, desktop)
            }.getOrElse {
                DesktopViewport(
                    width = width.takeIf { w -> w in MIN_WIDTH..MAX_WIDTH } ?: DEFAULT.width,
                    height = height.takeIf { h -> h in MIN_HEIGHT..MAX_HEIGHT } ?: DEFAULT.height,
                    zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM),
                    fitMode = mode,
                    desktop = desktop,
                ).let { candidate ->
                    runCatching { candidate }.getOrElse { DEFAULT.copy(fitMode = mode, desktop = desktop) }
                }
            }
        }
    }
}