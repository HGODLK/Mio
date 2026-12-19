package com.deskone.ui.components

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deskone.core.model.AppToast
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun BoxScope.DeskToast(toast: AppToast?) {
    AnimatedContent(
        targetState = toast, contentKey = { it?.id },
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
        transitionSpec = {
            (fadeIn(deskTween(190)) + slideInVertically(deskTween(240)) { it / 3 })
                .togetherWith(fadeOut(deskTween(140)) + slideOutVertically(deskTween(160)) { -it / 4 })
                .using(SizeTransform(clip = false) { _, _ -> deskTween(220) })
        },
        label = "操作提示",
    ) { current ->
        if (current != null) {
            WindowGlass(shape = RoundedCornerShape(14.dp)) {
                Text(current.text, color = LocalDeskPalette.current.textPrimary, fontSize = DeskType.detail,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}
