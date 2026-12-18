package com.deskone.core.model

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class DeskRatio(val label: String) {
    WIDE_16_10("16:10 · 三栏共存"),
    COMPACT_16_9("16:9 · 宽扁屏"),
    SQUARE_4_3("4:3 · 方屏办公"),
    PHONE("窄屏 · 抽屉"),
}

data class DeskLayoutMode(
    val ratio: DeskRatio,
    val sidebarOverlay: Boolean,
    val workbenchDocked: Boolean,
    val terminalPersistent: Boolean,
    val topBarHeight: Dp,
) {
    companion object {
        fun from(width: Dp, height: Dp): DeskLayoutMode {
            val w = width.value
            val h = height.value.coerceAtLeast(1f)
            val aspect = w / h
            return when {
                w < 760f || aspect > 2.05f -> DeskLayoutMode(DeskRatio.PHONE, true, false, false, 48.dp)
                aspect <= 1.37f -> DeskLayoutMode(DeskRatio.SQUARE_4_3, true, true, true, 48.dp)
                aspect >= 1.69f -> DeskLayoutMode(DeskRatio.COMPACT_16_9, true, true, false, 44.dp)
                else -> DeskLayoutMode(DeskRatio.WIDE_16_10, false, true, false, 52.dp)
            }
        }
    }
}

data class AppToast(val id: Long, val text: String)