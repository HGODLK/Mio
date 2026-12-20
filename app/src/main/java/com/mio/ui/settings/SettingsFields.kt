// Modified for DeskOne: 从 ModelSettingsSection 拆出的通用表单控件，供设置、服务商和登录弹窗复用。
package com.mio.ui.settings

import androidx.compose.animation.animateColorAsState
import com.mio.motion.deskTween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily

@Composable
internal fun SettingsField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    mono: Boolean = false,
    password: Boolean = false,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = singleLine,
        label = { Text(label, fontSize = SettingsType.secondary) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, fontSize = SettingsType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
        textStyle = TextStyle(color = palette.textPrimary, fontSize = SettingsType.body, fontFamily = if (mono) MonoFamily else androidx.compose.ui.text.font.FontFamily.Default),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        trailingIcon = trailing,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.textPrimary, unfocusedTextColor = palette.textPrimary,
            focusedContainerColor = palette.low, unfocusedContainerColor = palette.low,
            focusedBorderColor = palette.accent, unfocusedBorderColor = Color.Transparent,
            cursorColor = palette.accent, focusedLabelColor = palette.accent, unfocusedLabelColor = palette.textSecondary,
            focusedPlaceholderColor = palette.textMuted, unfocusedPlaceholderColor = palette.textMuted,
        ),
    )
}

/**
 * 设置页通用选项/按钮。
 *
 * 选中态使用高对比实底：accent 背景 + onAccent 文字 + SemiBold，未选中为 high 灰底 + textSecondary；
 * 这样协议选择、绑定 Agent、来源分段等所有调用点的选中项都能一眼分辨。
 * 部分调用点把 selected=true 当作主按钮样式（如“保存”“登录”），实底 accent 同样合适。
 * 禁用且选中保留强调色但降低不透明度，既看得出选中又不会像可点击。
 */
@Composable
internal fun SettingsChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val palette = LocalDeskPalette.current
    val background by animateColorAsState(
        targetValue = when {
            destructive && enabled -> palette.danger.copy(alpha = .09f)
            selected && enabled -> palette.accent
            selected -> palette.accent.copy(alpha = 0.78f)
            else -> palette.high
        },
        animationSpec = deskTween(150),
        label = "设置选项背景",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled && selected -> palette.onAccent.copy(alpha = 0.95f)
            !enabled -> palette.textMuted.copy(alpha = 0.55f)
            destructive -> palette.danger
            selected -> palette.onAccent
            else -> palette.textSecondary
        },
        animationSpec = deskTween(150),
        label = "设置选项文字",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = SettingsType.body,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}