package com.mio.ui.settings

import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.rounded.Description

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.motion.SettingsMotion
import com.mio.motion.deskTween
import com.mio.state.SettingsSection
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton

/** 各设置分类的图标。 */
internal fun settingsSectionIcon(section: SettingsSection): ImageVector = when (section) {
    SettingsSection.INTERACTION -> Icons.Rounded.Tune
    SettingsSection.PERMISSIONS -> Icons.Rounded.Shield
    SettingsSection.WORKSPACES -> Icons.Rounded.FolderOpen
    SettingsSection.DEVICES -> Icons.Rounded.Terminal
    SettingsSection.STORAGE -> Icons.Rounded.Storage
    SettingsSection.GENERAL -> Icons.Rounded.Tune
    SettingsSection.APPEARANCE -> Icons.Rounded.Palette
    SettingsSection.MODELS -> Icons.Rounded.AutoAwesome
    SettingsSection.AGENTS -> Icons.Rounded.SmartToy
    SettingsSection.PERSONALIZATION -> Icons.Rounded.EditNote
    SettingsSection.CHAT -> Icons.Rounded.ChatBubbleOutline
    SettingsSection.EXTENSIONS -> Icons.Rounded.Extension
    SettingsSection.FILES -> Icons.Rounded.FolderOpen
    SettingsSection.RUNTIME -> Icons.Rounded.Terminal
    SettingsSection.ABOUT -> Icons.Rounded.Info
}

/** 平板双栏左侧导航：标题、搜索与分类列表（搜索时切换为结果列表）。 */
@Composable
internal fun SettingsSideNav(
    sections: List<SettingsSection>,
    selected: SettingsSection,
    query: String,
    onQueryChange: (String) -> Unit,
    onSelectSection: (SettingsSection) -> Unit,
    onOpenEntry: (SettingsSearchEntry) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        SettingsPageTitle(
            text = "设置",
            modifier = Modifier.padding(start = 24.dp, end = 16.dp, top = 22.dp, bottom = 14.dp),
        )
        SettingsSearchField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(12.dp))
        // 两个列表各自记住滚动位置，搜索与分类来回切换时不会被重置。
        val navScroll = rememberScrollState()
        val resultScroll = rememberScrollState()
        SettingsSearchSwitch(
            searching = query.isNotBlank(),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { searching ->
            if (searching) {
                SettingsSearchResults(
                    query = query,
                    onOpenEntry = onOpenEntry,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight()
                        .verticalScroll(resultScroll).padding(horizontal = 12.dp),
                )
            } else {
                SettingsNavList(
                    sections = sections - SettingsSection.ABOUT,
                    selected = selected,
                    onSelectSection = onSelectSection,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight()
                        .verticalScroll(navScroll).padding(horizontal = 10.dp),
                )
            }
        }
        if (query.isBlank()) Box(Modifier.padding(horizontal = 10.dp)) {
            SettingsNavItem(SettingsSection.ABOUT, selected == SettingsSection.ABOUT) { onSelectSection(SettingsSection.ABOUT) }
        }
        Column(Modifier.padding(horizontal = 10.dp)) {
            Spacer(Modifier.height(8.dp))
            SettingsCardDivider()
            Spacer(Modifier.height(8.dp))
            ExitMioRow(onExit)
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** 分类列表：唯一一块滑动选中背景 + 上层图标文字，避免两个选中项同时高亮。 */
@Composable
private fun SettingsNavList(
    sections: List<SettingsSection>,
    selected: SettingsSection,
    onSelectSection: (SettingsSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val selectedIndex = sections.indexOf(selected).coerceAtLeast(0)
    val headings = sections.take(selectedIndex + 1).count { it.groupHeading() != null }
    val indicatorOffset by animateDpAsState(
        targetValue = SettingsMotion.navIndicatorOffset(selectedIndex) + (28.dp + SettingsMotion.NavItemSpacing) * headings,
        animationSpec = deskTween(SettingsMotion.NAV_INDICATOR_MILLIS),
        label = "设置导航选中块",
    )
    Box(modifier.fillMaxWidth()) {
        if (selected in sections) Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, indicatorOffset.roundToPx()) }
                .height(SettingsMotion.NavItemHeight)
                .clip(RoundedCornerShape(SettingsMotion.NavIndicatorRadius))
                .background(palette.selected),
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SettingsMotion.NavItemSpacing)) {
            sections.forEach { item ->
                item.groupHeading()?.let { label ->
                    Box(Modifier.height(28.dp).padding(start = 10.dp), contentAlignment = Alignment.CenterStart) {
                        SettingsCaption(label)
                    }
                }
                SettingsNavItem(item, selected = item == selected, onClick = { onSelectSection(item) })
            }
        }
    }
}

@Composable
private fun SettingsNavItem(item: SettingsSection, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    // 已选中项不叠加悬停背景；悬停只是独立于选中状态的淡入淡出。
    val hoverActive = hovered && !selected
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hoverActive) 1f else 0f,
        animationSpec = deskTween(
            responseMillis = if (hoverActive) SettingsMotion.NAV_HOVER_IN_MILLIS else SettingsMotion.NAV_HOVER_OUT_MILLIS,
        ),
        label = "设置导航悬停",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) palette.textPrimary else palette.textSecondary,
        animationSpec = deskTween(SettingsMotion.NAV_COLOR_MILLIS),
        label = "设置导航文字",
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) palette.accent else palette.textSecondary,
        animationSpec = deskTween(SettingsMotion.NAV_COLOR_MILLIS),
        label = "设置导航图标",
    )
    val shape = RoundedCornerShape(SettingsMotion.NavIndicatorRadius)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(SettingsMotion.NavItemHeight)
            .clip(shape)
            // 自管 interactionSource 并关闭 indication：没有 Material 水波纹覆盖滑动选中块。
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
    ) {
        // 悬停背景独立成层：已选中项根本不绘制；透明度走图层，淡入 110ms / 淡出 150ms。
        if (!selected) {
            Box(
                Modifier.matchParentSize().graphicsLayer { alpha = hoverAlpha }.background(palette.hover, shape),
            )
        }
        Row(
            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = SettingsMotion.NavContentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SettingsMotion.NavIconSpacing),
        ) {
            Icon(
                imageVector = settingsSectionIcon(item),
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(SettingsMotion.NavIconSize),
            )
            Text(
                text = item.label,
                color = labelColor,
                fontSize = SettingsMotion.NavLabelSize,
                lineHeight = 20.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 手机单栏设置首页：搜索 + 分类列表；输入关键词后直接显示搜索结果。 */
@Composable
internal fun SettingsPhoneRoot(
    query: String,
    onQueryChange: (String) -> Unit,
    onSelectSection: (SettingsSection) -> Unit,
    onOpenEntry: (SettingsSearchEntry) -> Unit,
    onExit: () -> Unit,
    scrollState: ScrollState,
) {
    SettingsPage(scrollState) {
        SettingsSearchField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
        SettingsSearchSwitch(searching = query.isNotBlank()) { searching ->
            if (!searching) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsCatalog.visibleSections.forEach { section ->
                        section.groupHeading()?.let { SettingsGroupTitle(it) }
                        SettingsCategoryRow(section = section, onClick = { onSelectSection(section) })
                    }
                    Spacer(Modifier.height(4.dp))
                    SettingsCardDivider()
                    ExitMioRow(onExit)
                }
            } else {
                SettingsSearchResults(query = query, onOpenEntry = onOpenEntry)
            }
        }
    }
}

@Composable
private fun SettingsCategoryRow(section: SettingsSection, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.container.copy(alpha = .52f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(palette.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(settingsSectionIcon(section), contentDescription = null, tint = palette.accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = section.label,
                color = palette.textPrimary,
                fontSize = SettingsType.cardTitle,
                lineHeight = SettingsType.cardTitleLine,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = settingsSectionDescription(section),
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(20.dp))
    }
}

/** 退出 Mio：平板固定在左侧导航最底部，手机位于首页列表最末。 */
@Composable
private fun ExitMioRow(onExit: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(SettingsMotion.NavIndicatorRadius))
            .clickable(role = Role.Button, onClick = onExit).padding(horizontal = SettingsMotion.NavContentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SettingsMotion.NavIconSpacing),
    ) {
        Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(SettingsMotion.NavIconSize), palette.danger)
        Text("退出 Mio", color = palette.danger, fontSize = SettingsMotion.NavLabelSize)
    }
}

/** 搜索结果列表：标题、分类与说明，点击直达对应设置页。 */
@Composable
internal fun SettingsSearchResults(
    query: String,
    onOpenEntry: (SettingsSearchEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val results = remember(query) { SettingsCatalog.search(query) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = if (results.isEmpty()) "没有找到相关设置" else "找到 ${results.size} 项设置",
            color = palette.textSecondary,
            fontSize = SettingsType.secondary,
            lineHeight = SettingsType.secondaryLine,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        if (results.isEmpty()) {
            Text(
                text = "试试“主题”“服务商”“Agent”“日志”“文件”等关键词。",
                color = palette.textMuted,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else {
            results.forEach { entry ->
                SettingsSearchResultRow(entry = entry, onClick = { onOpenEntry(entry) })
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SettingsSearchResultRow(entry: SettingsSearchEntry, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.container.copy(alpha = .52f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.title,
                color = palette.textPrimary,
                fontSize = SettingsType.body,
                lineHeight = SettingsType.bodyLine,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = entry.section.label,
                color = palette.accent,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                maxLines = 1,
            )
        }
        Text(
            text = entry.description,
            color = palette.textSecondary,
            fontSize = SettingsType.secondary,
            lineHeight = SettingsType.secondaryLine,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 手机二级页与分类页顶部可能需要的搜索入口（回到设置首页搜索）。 */
@Composable
internal fun SettingsTopBarSearchAction(onClick: () -> Unit) {
    DeskIconButton(
        icon = Icons.Rounded.Search,
        contentDescription = "搜索设置",
        onClick = onClick,
    )
}
private fun SettingsSection.groupHeading(): String? = when (this) {
    SettingsSection.INTERACTION -> "偏好设置"
    SettingsSection.AGENTS -> "AI 与工具"
    SettingsSection.WORKSPACES -> "工作环境"
    else -> null
}
