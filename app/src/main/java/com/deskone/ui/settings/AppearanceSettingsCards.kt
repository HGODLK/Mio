package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.UiScalePolicy
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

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
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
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
                    Spacer(Modifier.width(12.dp))
                    UiScaleStepper(percent = percent, onStep = onStep)
                }
            }
        }
    }
}

@Composable
private fun ScaleLabels(modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Column(modifier) {
        Text("界面大小", color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 20.sp)
        Text(
            "调整全部文字、控件与间距，立即生效并永久保存",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun UiScaleStepper(percent: Int, onStep: (Int) -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(11.dp))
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
            fontSize = DeskType.detail,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .widthIn(min = 48.dp)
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
            .size(width = 36.dp, height = 36.dp)
            .semantics { contentDescription = description }
            .clip(RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.45f),
            fontSize = DeskType.title,
            fontWeight = FontWeight.Medium,
        )
    }
}
