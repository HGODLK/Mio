package com.deskone.ui.sidebar

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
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
 * 未选中：文字主色 3%；选中：强调色 7%；描边：文字主色 8%；会话拖拽悬停到工作区时强调描边。
 */
@Composable
internal fun ProjectGroup(
    selected: Boolean,
    dropTarget: Boolean = false,
    motionKey: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalDeskPalette.current
    val shape = RoundedCornerShape(DeskGlassDefaults.WorkspaceCardCornerRadius)
    val fill by animateColorAsState(
        when {
            dropTarget -> palette.accent.copy(alpha = 0.12f)
            selected -> palette.accent.copy(alpha = 0.07f)
            else -> palette.textPrimary.copy(alpha = 0.03f)
        },
        deskTween(180), label = "工作区底色",
    )
    val edge by animateColorAsState(
        if (dropTarget) palette.accent else palette.textPrimary.copy(alpha = 0.08f),
        deskTween(180), label = "工作区描边",
    )
    // 拖拽悬停到卡片时轻微抬起，与强调描边一起给出可落位反馈。
    val lift by animateFloatAsState(if (dropTarget) 1.012f else 1f, deskTween(160), label = "工作区落位抬起")
    Column(
        modifier.fillMaxWidth().sidebarSelectionItem(motionKey).animateContentSize(deskTween(220))
            .padding(vertical = 4.dp).clip(shape)
            .background(fill)
            .border(if (dropTarget) 1.5.dp else 1.dp, edge, shape)
            .graphicsLayer {
                scaleX = lift
                scaleY = lift
            }
            .padding(5.dp),
        content = content,
    )
}

@Composable
internal fun Modifier.projectChevron(collapsed: Boolean): Modifier {
    val angle = animateFloatAsState(if (collapsed) 0f else 90f, deskTween(280), label = "分组箭头")
    return graphicsLayer { rotationZ = angle.value }
}

@Composable
internal fun ProjectThreads(expanded: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(deskTween(320)) + fadeIn(deskTween(240, 40)) + slideInVertically(deskTween(320)) { -it / 12 },
        exit = shrinkVertically(deskTween(240)) + fadeOut(deskTween(160)) + slideOutVertically(deskTween(240)) { -it / 12 },
    ) {
        Column(Modifier.fillMaxWidth().animateContentSize(deskTween(300)), content = content)
    }
}
