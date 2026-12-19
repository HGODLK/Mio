package com.deskone.data.browser

data class DesktopViewport(val width: Int = 1920, val height: Int = 1080, val zoom: Int = 100) {
    init {
        require(width in 320..3840 && height in 320..2560 && width * height <= 8294400) { "分辨率超出范围" }
        require(zoom in 50..200) { "缩放范围为 50% 至 200%" }
    }
}
