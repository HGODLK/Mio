package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.UiScalePolicy
import com.deskone.theme.DarkPalette
import com.deskone.theme.DeskPalette
import com.deskone.theme.LightPalette
import com.deskone.theme.LocalDeskPalette

/** 主题选项与预览的纯逻辑，便于 JVM 单测。 */
internal enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

internal fun themeModeOf(light: Boolean?): ThemeMode = when (light) {
    null -> ThemeMode.SYSTEM
    true -> ThemeMode.LIGHT
    false -> ThemeMode.DARK
}

internal fun themeLightOf(mode: ThemeMode): Boolean? = when (mode) {
    ThemeMode.SYSTEM -> null
    ThemeMode.LIGHT -> true
    ThemeMode.DARK -> false
}

internal data class ThemePreviewSpec(val light: Boolean, val split: Boolean)

/** 跟随系统用左右浅/深分屏预览；浅色/深色用整块预览。 */
internal fun themePreviewSpec(mode: ThemeMode, systemDark: Boolean): ThemePreviewSpec = when (mode) {
    ThemeMode.SYSTEM -> ThemePreviewSpec(light = !systemDark, split = true)
    ThemeMode.LIGHT -> ThemePreviewSpec(light = true, split = false)
    ThemeMode.DARK -> ThemePreviewSpec(light = false, split = false)
}

/** “外观”分类：主题预览与即时生效、界面大小、界面动画帧率。 */
@Composable
internal fun AppearanceSettingsSection(graph: AppGraph, scrollState: ScrollState) {
    val theme by graph.settings.themeLight.collectAsState()
    val systemDark = isSystemInDarkTheme()
    SettingsPage(scrollState) {
        SettingsGroupTitle("主题", Modifier.searchTarget("theme"))
        SettingsCard { com.deskone.theme.AccentChoices() }
        ThemePreviewCard(
            selected = themeModeOf(theme),
            systemDark = systemDark,
            onSelect = { mode -> graph.settings.setThemeLight(themeLightOf(mode)) },
        )
        SettingsGroupTitle("显示与交互")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppearanceScaleCard(graph, Modifier.searchTarget("ui-scale"))
            // 帧率设置由 motion 包统一维护，这里只负责在外观页内嵌展示。
            androidx.compose.foundation.layout.Box(Modifier.searchTarget("frame-rate")) { com.deskone.motion.FrameRateSetting() }
        }
    }
}

@Composable
private fun ThemePreviewCard(
    selected: ThemeMode,
    systemDark: Boolean,
    onSelect: (ThemeMode) -> Unit,
) {
    val palette = LocalDeskPalette.current
    SettingsCard {
        SettingsCardBody {
            Text(
                text = "主题",
                color = palette.textPrimary,
                fontSize = SettingsType.cardTitle,
                lineHeight = SettingsType.cardTitleLine,
                fontWeight = FontWeight.SemiBold,
            )
            SettingsDescription("点击立即生效，下方预览会同步显示当前配色。")
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeMode.entries.forEach { mode ->
                    ThemeOptionTile(
                        mode = mode,
                        selected = mode == selected,
                        systemDark = systemDark,
                        onClick = { onSelect(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeOptionTile(
    mode: ThemeMode,
    selected: Boolean,
    systemDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val spec = themePreviewSpec(mode, systemDark)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) palette.accentSoft else palette.low)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemePreviewMock(spec, Modifier.fillMaxWidth().height(62.dp))
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = "已选", tint = palette.accent, modifier = Modifier.size(14.dp))
            }
            Text(
                text = mode.label,
                color = if (selected) palette.textPrimary else palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 主题缩略预览：只展示标题条、文本条、卡片块与强调按钮，不复制真实页面内容。 */
@Composable
private fun ThemePreviewMock(spec: ThemePreviewSpec, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    val base = if (spec.light) LightPalette.base else DarkPalette.base
    Box(modifier.clip(shape).background(base)) {
        if (spec.split) {
            Row(Modifier.fillMaxSize()) {
                PreviewPane(LightPalette, Modifier.weight(1f))
                Spacer(Modifier.width(1.dp).fillMaxHeight().background(Color.Black.copy(alpha = 0.08f)))
                PreviewPane(DarkPalette, Modifier.weight(1f))
            }
        } else {
            PreviewPane(if (spec.light) LightPalette else DarkPalette, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun PreviewPane(palette: DeskPalette, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth(0.62f)
                .height(4.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(palette.accent),
        )
        Box(
            Modifier
                .fillMaxWidth(0.86f)
                .height(3.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(palette.textSecondary.copy(alpha = 0.55f)),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.container),
            )
            Box(
                Modifier
                    .size(width = 18.dp, height = 10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(palette.accent),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(palette.container.copy(alpha = 0.75f)),
        )
    }
}

/** 卡片内容区窄于该值时，步进器换到说明文字下方，避免大字号或窄屏把说明挤成一列窄条。 */
private val ScaleCardStackBreakpoint = 300.dp

/**
 * “外观”组里的界面大小卡片：− / 当前百分比 / +，沿用浏览器缩放三件套的视觉。
 * 点击立即写入 [com.deskone.state.FeatureSettingsController.setUiScalePercent]（即时生效并永久保存）；
 * 到达 80% / 130% 边界时对应的步进按钮禁用。
 */
@Composable
internal fun AppearanceScaleCard(graph: AppGraph, modifier: Modifier = Modifier) {
    val storedPercent by graph.features.uiScalePercent.collectAsState()
    val percent = UiScalePolicy.clamp(storedPercent)
    SettingsCard(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
            val onStep: (Int) -> Unit = { delta ->
                // 连续快点时以控制器当前值为准，避免用到上一帧的旧百分比。
                val current = UiScalePolicy.clamp(graph.features.uiScalePercent.value)
                graph.features.setUiScalePercent(UiScalePolicy.step(current, delta))
            }
            if (maxWidth < ScaleCardStackBreakpoint) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ScaleLabels()
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        UiScaleStepper(percent = percent, onStep = onStep)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ScaleLabels(Modifier.weight(1f))
                    Spacer(Modifier.width(14.dp))
                    UiScaleStepper(percent = percent, onStep = onStep)
                }
            }
        }
    }
}

@Composable
private fun ScaleLabels(modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = "界面大小",
            color = palette.textPrimary,
            fontSize = SettingsType.cardTitle,
            lineHeight = SettingsType.cardTitleLine,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "调整全部文字、控件与间距，立即生效并永久保存",
            color = palette.textSecondary,
            fontSize = SettingsType.secondary,
            lineHeight = SettingsType.secondaryLine,
        )
    }
}

@Composable
private fun UiScaleStepper(percent: Int, onStep: (Int) -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.low),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScaleStepButton(
            label = "−",
            description = "缩小界面",
            enabled = percent > UiScalePolicy.MIN_PERCENT,
            onClick = { onStep(-1) },
        )
        Text(
            text = UiScalePolicy.label(percent),
            color = palette.textPrimary,
            fontSize = SettingsType.body,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .widthIn(min = 52.dp)
                .semantics { contentDescription = "当前界面大小 ${UiScalePolicy.label(percent)}" },
        )
        ScaleStepButton(
            label = "+",
            description = "放大界面",
            enabled = percent < UiScalePolicy.MAX_PERCENT,
            onClick = { onStep(1) },
        )
    }
}

@Composable
private fun ScaleStepButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(
        modifier = Modifier
            .size(width = 38.dp, height = 38.dp)
            .semantics { contentDescription = description }
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.45f),
            fontSize = SettingsType.sectionTitle,
            fontWeight = FontWeight.Medium,
        )
    }
}