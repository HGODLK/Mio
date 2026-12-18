package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskPill
import com.deskone.theme.DeskType

@Composable
fun WelcomePane(
    projectName: String,
    onPrefill: (String) -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 620.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.container)
                    .border(1.dp, palette.strong, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(">_", color = palette.accent, fontFamily = MonoFamily, fontSize = DeskType.display, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = buildAnnotatedString {
                    append("你想让我们在 ")
                    withStyle(SpanStyle(color = palette.accent, textDecoration = TextDecoration.Underline)) { append(projectName) }
                    append(" 中构建什么？")
                },
                color = palette.textPrimary,
                fontSize = DeskType.display,
                lineHeight = 32.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "真实流式对话 · 本地工作区读写 · 唯一 System WebView CDP",
                color = palette.textMuted,
                fontSize = DeskType.detail,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DeskPill(
                    text = "检查工作区与 Git 变更",
                    background = palette.container,
                    border = palette.subtle,
                    onClick = { onPrefill("请列出当前工作区文件，并总结当前 Git 变更。") },
                )
                DeskPill(
                    text = "查看 WebView CDP",
                    background = palette.container,
                    border = palette.subtle,
                    onClick = onOpenBrowser,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "写入文件前会触发 SafetyGate 权限审批；可在设置 → 模型渠道配置真实端点。",
                color = palette.textMuted,
                fontSize = DeskType.caption,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
    }
}