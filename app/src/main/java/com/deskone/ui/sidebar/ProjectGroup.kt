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
import com.deskone.ui.components.DeskGlassDefaults

/**
 * 侧栏工作区卡片：圆角 16dp，底色用半透明主题色而不是不透明卡片，保证外层玻璃能透出真实背景。
 * 未选中：文字主色 3%；选中：强调色 7%；描边：文字主色 8%。
 * 展开动画 220ms、收起动画 180ms。
 */
@Composable
internal fun ProjectGroup(
    selected: Boolean,
    expanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalDeskPalette.current
    val shape = RoundedCornerShape(DeskGlassDefaults.WorkspaceCardCornerRadius)
    val fill by animateColorAsState(
        if (selected) palette.accent.copy(alpha = 0.07f) else palette.textPrimary.copy(alpha = 0.03f),
        deskTween(180), label = "工作区底色",
    )
    val edge by animateColorAsState(
        palette.textPrimary.copy(alpha = 0.08f),
        deskTween(180), label = "工作区描边",
    )
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape)
            .background(fill)
            .border(1.dp, edge, shape)
            .animateContentSize(deskTween(if (expanded) 220 else 180))
            .padding(5.dp),
        content = content,
    )
}
