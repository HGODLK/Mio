package com.mio.ui.workbench

import android.app.Activity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.map

/** 把屏幕隔成两半的铰链区域（窗口像素坐标）；普通屏幕与完全展开时为 null。 */
@Composable
internal fun rememberHinge(): Rect? {
    val activity = LocalContext.current as? Activity ?: return null
    val flow = remember(activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { info ->
            info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.isSeparating }?.bounds
                ?.let { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
        }
    }
    return flow.collectAsState(null).value
}
