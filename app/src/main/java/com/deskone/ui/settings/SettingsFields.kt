// Modified for DeskOne: 从 ModelSettingsSection 拆出的通用表单控件，供设置、服务商和登录弹窗复用。
package com.deskone.ui.settings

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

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
        label = { Text(label, fontSize = DeskType.caption) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
        textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.detail, fontFamily = if (mono) MonoFamily else androidx.compose.ui.text.font.FontFamily.Default),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        trailingIcon = trailing,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.textPrimary, unfocusedTextColor = palette.textPrimary,
            focusedContainerColor = palette.low, unfocusedContainerColor = palette.low,
            focusedBorderColor = palette.accent, unfocusedBorderColor = palette.strong,
            cursorColor = palette.accent, focusedLabelColor = palette.accent, unfocusedLabelColor = palette.textMuted,
            focusedPlaceholderColor = palette.textMuted, unfocusedPlaceholderColor = palette.textMuted,
        ),
    )
}

@Composable
internal fun SettingsChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalDeskPalette.current
    val background = androidx.compose.animation.animateColorAsState(
        if (selected) palette.accentSoft else palette.high,
        animationSpec = androidx.compose.animation.core.tween(150),
        label = "设置选项背景",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background.value)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> palette.textMuted.copy(alpha = 0.55f)
                selected -> palette.accent
                else -> palette.textSecondary
            },
            fontSize = DeskType.body,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
