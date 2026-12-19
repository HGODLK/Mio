package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

/*
 * 设置页的分组样式照 MusicOne：小标题用强调色，同组的设置项放在一张 20dp 圆角卡片里，
 * 行与行之间用缩进的细线隔开，每行至少 52dp。
 */

@Composable
internal fun SettingsGroupTitle(text: String, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = palette.accent,
        fontSize = DeskType.body,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
    )
}

@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.container)
            .padding(vertical = 4.dp),
        content = content,
    )
}

@Composable
internal fun SettingsCardDivider() {
    val palette = LocalDeskPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.7.dp)
            .background(palette.strong.copy(alpha = 0.45f)),
    )
}

/** 卡片里的一行：标题、说明，右侧放操作。 */
@Composable
internal fun SettingsRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 20.sp)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** 卡片里自由排版的一块内容，左右与行对齐。 */
@Composable
internal fun SettingsCardBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        content = content,
    )
}

/**
 * “使用中”的静态标签：与“使用”按钮同高，用浅强调色底 + 勾选图标表示当前选中。
 * 它不是可点击的按钮，避免再出现深色实底的“假按钮”造成两套选中态。
 */
@Composable
internal fun SettingsInUseTag(modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.accentSoft)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = "使用中",
            color = palette.accent,
            fontSize = DeskType.body,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
