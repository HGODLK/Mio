package com.mio.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton

/*
 * 设置页的统一排版与基础组件：
 * 标题层级 26 / 18 / 16，说明 14，次要信息 13；卡片不加描边，主要靠留白和底色区分层次，
 * 行尾操作统一右对齐。
 */

internal object SettingsType {
    val pageTitle: TextUnit = 26.sp
    val pageTitleLine: TextUnit = 34.sp
    val sectionTitle: TextUnit = 18.sp
    val sectionTitleLine: TextUnit = 26.sp
    val cardTitle: TextUnit = 16.sp
    val cardTitleLine: TextUnit = 22.sp
    val body: TextUnit = 14.sp
    val bodyLine: TextUnit = 20.sp
    val secondary: TextUnit = 13.sp
    val secondaryLine: TextUnit = 18.sp
}

/** 设置页主标题（26sp）：分类页、二级页与手机首页共用。 */
@Composable
internal fun SettingsPageTitle(text: String, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = palette.textPrimary,
        fontSize = SettingsType.pageTitle,
        lineHeight = SettingsType.pageTitleLine,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** 页内分组标题（18sp），提高对比度：使用主文字色而不是强调色。 */
@Composable
internal fun SettingsGroupTitle(text: String, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = palette.textPrimary,
        fontSize = SettingsType.sectionTitle,
        lineHeight = SettingsType.sectionTitleLine,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    )
}

/** 说明文字（14sp），使用 textSecondary 保证可读对比。 */
@Composable
internal fun SettingsDescription(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = LocalDeskPalette.current.textSecondary,
        fontSize = SettingsType.body,
        lineHeight = SettingsType.bodyLine,
        modifier = modifier,
    )
}

/** 次要信息（13sp）。 */
@Composable
internal fun SettingsCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = LocalDeskPalette.current.textSecondary,
        fontSize = SettingsType.secondary,
        lineHeight = SettingsType.secondaryLine,
        modifier = modifier,
    )
}

/** 无描边圆角卡片：填充色区分层次，圆角 20dp，上下留出呼吸空间。 */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.container.copy(alpha = .38f))
            .padding(vertical = 6.dp),
        content = content,
    )
}

/** 保留给仍需要极细分隔的场景；设置页正文尽量用留白代替分隔线。 */
@Composable
internal fun SettingsCardDivider() {
    val palette = LocalDeskPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(0.5.dp)
            .background(palette.strong.copy(alpha = 0.18f)),
    )
}

/** 卡片里的一行：标题 16sp、说明 13sp，右侧放操作且统一靠右对齐。 */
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
            .heightIn(min = 46.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = SettingsType.cardTitle,
                lineHeight = SettingsType.cardTitleLine,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(14.dp))
            Box(contentAlignment = Alignment.CenterEnd) { trailing() }
        }
    }
}

/** 卡片里自由排版的一块内容，左右与行对齐。 */
@Composable
internal fun SettingsCardBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** 整页滚动容器：左右统一留白，底部留出空间，不让内容贴边。 */
@Composable
internal fun SettingsPage(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** 设置页搜索框：浅底无未聚焦描边，非空时右侧出现清除按钮。 */
@Composable
internal fun SettingsSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索设置",
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        placeholder = {
            Text(placeholder, color = palette.textMuted, fontSize = SettingsType.body)
        },
        textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = SettingsType.body, lineHeight = SettingsType.bodyLine),
        leadingIcon = {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
        },
        trailingIcon = {
            if (value.isNotEmpty()) {
                DeskIconButton(Icons.Rounded.Close, "清除搜索", { onValueChange("") }, size = 28.dp, iconSize = 16.dp)
            }
        },
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.textPrimary,
            unfocusedTextColor = palette.textPrimary,
            focusedContainerColor = palette.container,
            unfocusedContainerColor = palette.container,
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = Color.Transparent,
            cursorColor = palette.accent,
            focusedPlaceholderColor = palette.textMuted,
            unfocusedPlaceholderColor = palette.textMuted,
        ),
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
            color = palette.textPrimary,
            fontSize = SettingsType.body,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 设置卡片的选中勾：外观、文件读取等卡片共用。 */
@Composable
internal fun CheckMark(selected: Boolean) {
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = "已选", tint = LocalDeskPalette.current.accent, modifier = Modifier.size(18.dp))
        }
    }
}