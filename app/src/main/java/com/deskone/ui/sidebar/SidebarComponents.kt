package com.deskone.ui.sidebar

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.core.model.ChatThread
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskGlassDefaults
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.settings.SettingsChoice

/** 侧栏主列表与搜索共用的可见会话过滤规则。 */
internal fun sidebarLiveThreads(threads: List<ChatThread>): List<ChatThread> =
    threads.filter { !it.archived && (it.messages.isNotEmpty() || it.title != "新对话" && !it.isDraft) }

/** 侧栏内部页顶部：返回按钮 + 标题 + 可选收起按钮，布局与设置二级页一致。 */
@Composable
internal fun SidebarPageHeader(
    title: String,
    onBack: () -> Unit,
    onCollapse: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    Row(
        modifier.fillMaxWidth().height(52.dp).padding(start = 6.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DeskIconButton(Icons.Rounded.KeyboardArrowLeft, "返回", onBack, size = 30.dp, iconSize = 18.dp)
        Text(
            text = title,
            color = palette.textPrimary,
            fontSize = DeskType.title,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        if (onCollapse != null) {
            DeskIconButton(Icons.Rounded.Close, "收起侧栏", onCollapse, size = 30.dp, iconSize = 16.dp)
        }
    }
}

@Composable
internal fun SidebarSectionHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalDeskPalette.current.textMuted,
        fontSize = DeskType.caption,
        modifier = modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
    )
}

@Composable
internal fun SidebarSectionHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalDeskPalette.current.textMuted,
        fontSize = DeskType.detail,
        modifier = modifier.padding(start = 12.dp, top = 4.dp, bottom = 6.dp),
    )
}

/** 紧凑文本操作，用于任务行的“停止/追加/跳转/允许/拒绝”等快捷动作。 */
@Composable
internal fun SidebarTextAction(
    text: String,
    color: Color = LocalDeskPalette.current.accent,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = if (enabled) color else palette.textMuted.copy(alpha = 0.5f),
        fontSize = DeskType.caption,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
    )
}

/** 内联改名条：保存或跳过（未命名工作区可直接跳过，不阻塞创建）。 */
@Composable
internal fun SidebarInlineRename(
    value: String,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "名称",
) {
    val palette = LocalDeskPalette.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(palette.low)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            if (value.isEmpty()) {
                Text("输入$label", color = palette.textMuted, fontSize = DeskType.detail)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.detail),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingsChoice("跳过", false, onSkip, Modifier.weight(1f))
            SettingsChoice("保存", true, onSave, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun SidebarSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).height(38.dp)
            .clip(RoundedCornerShape(DeskGlassDefaults.MenuRowCornerRadius))
            .background(palette.textPrimary.copy(alpha = 0.05f))
            .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("搜索会话或消息", color = palette.textMuted, fontSize = DeskType.body)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.body),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        DeskIconButton(Icons.Rounded.Close, "关闭搜索", onClose, size = 30.dp, iconSize = 15.dp)
    }
}

/** 侧栏右侧的“多久前”，只到天，再久就写月日。 */
internal fun relativeTime(epochMillis: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = ((now - epochMillis).coerceAtLeast(0L)) / 60_000L
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes} 分钟"
        minutes < 60 * 24 -> "${minutes / 60} 小时"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} 天"
        else -> java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA).format(java.util.Date(epochMillis))
    }
}

@Composable
internal fun SidebarActions(title: String, dismiss: () -> Unit, content: @Composable () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = dismiss)
    Column(Modifier.fillMaxWidth().heightIn(max = 224.dp)) {
        SidebarPageHeader(title, dismiss, null)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { content() }
    }
}
