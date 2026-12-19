package com.deskone.ui.sidebar

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun ProjectGroup(selected: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalDeskPalette.current
    val shape = RoundedCornerShape(16.dp)
    val edge by animateColorAsState(
        if (selected) palette.accent.copy(alpha = 0.38f) else palette.subtle,
        deskTween(180), label = "工作区选中",
    )
    val fill by animateColorAsState(if (selected) palette.base else palette.low, deskTween(180), label = "工作区底色")
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape)
            .background(fill)
            .border(1.dp, edge, shape).animateContentSize(deskTween(220)).padding(5.dp),
        content = content,
    )
}
