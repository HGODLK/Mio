package com.deskone.ui.chat

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskPill
import com.deskone.theme.DeskType
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.Icons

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
                    .background(palette.container),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = buildAnnotatedString {
                    append("想在 ")
                    withStyle(SpanStyle(color = palette.textEmph)) { append(projectName) }
                    append(" 里做点什么？")
                },
                color = palette.textPrimary,
                fontSize = DeskType.display,
                lineHeight = 32.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "可以读写项目文件、打开网页、预览文档，写入文件前会先问你。",
                color = palette.textMuted,
                fontSize = DeskType.detail,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DeskPill(
                    text = "看看项目和 Git 改动",
                    background = palette.container,
                    onClick = { onPrefill("请列出当前工作区文件，并总结当前 Git 变更。") },
                )
                DeskPill(
                    text = "打开浏览器",
                    background = palette.container,
                    onClick = onOpenBrowser,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "还没配置模型的话，可以在设置里的模型渠道添加。",
                color = palette.textMuted,
                fontSize = DeskType.caption,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
    }
}