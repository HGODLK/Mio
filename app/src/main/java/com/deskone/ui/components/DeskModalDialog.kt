package com.deskone.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.ProvideUiScaleDensity
import kotlinx.coroutines.launch

/**
 * 普通实色模态弹窗：进入 220ms、退出 150ms 的透明度/缩放，关闭请求先播放退出再真正卸载，
 * 避免普通操作弹窗打开有动画、关闭直接消失。不使用实时背景模糊。
 */
@Composable
fun DeskModalDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    content: @Composable ColumnScope.(requestClose: () -> Unit) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { progress.animateTo(1f, deskTween(280)) }
    val requestClose: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                progress.animateTo(0f, deskTween(190))
                onDismissRequest()
            }
        }
    }
    Dialog(onDismissRequest = requestClose, properties = properties) {
        // Dialog 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        ProvideUiScaleDensity {
            com.deskone.ui.components.FloatingWindowDim()
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.06f)).clickable(interactionSource = null, indication = null, onClick = requestClose), contentAlignment = Alignment.Center) {
                com.deskone.ui.components.WindowGlass(
                    modifier = modifier.graphicsLayer { val p = progress.value.coerceIn(0f, 1f)
                        scaleX = 0.92f + 0.08f * p
                        scaleY = scaleX
                        translationY = 18.dp.toPx() * (1f - p) }.clickable { },
                ) {
                    Column(Modifier.animateContentSize(deskTween(230)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = { content(requestClose) })
                }
            }
        }
    }
}
