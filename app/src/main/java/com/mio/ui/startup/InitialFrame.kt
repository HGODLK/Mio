package com.mio.ui.startup

import androidx.compose.runtime.*

internal class InitialFrame {
    var drawn by mutableStateOf(false)
    var waiting by mutableIntStateOf(0)
}

internal val LocalInitialFrame = staticCompositionLocalOf<InitialFrame?> { null }

// 只等待实际挂载的面板，避免隐藏的聊天页阻塞启动。
@Composable
internal fun AwaitInitialLayout(pending: Boolean) {
    val frame = LocalInitialFrame.current ?: return
    if (pending) DisposableEffect(frame) {
        frame.waiting++
        onDispose { frame.waiting-- }
    }
}
