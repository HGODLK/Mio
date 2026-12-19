package com.deskone.ui.settings

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// 每次选择搜索结果只定位一次，返回此前访问的分类时保留手动滚动位置。
internal class SettingsSearchTarget {
    var id by mutableStateOf<String?>(null)
}

internal val LocalSettingsSearchTarget = compositionLocalOf<SettingsSearchTarget?> { null }

@Composable
internal fun Modifier.searchTarget(id: String): Modifier {
    val target = LocalSettingsSearchTarget.current ?: return this
    if (target.id != id) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(id) {
        withFrameNanos { }
        try {
            requester.bringIntoView()
        } finally {
            if (target.id == id) target.id = null
        }
    }
    return bringIntoViewRequester(requester)
}
