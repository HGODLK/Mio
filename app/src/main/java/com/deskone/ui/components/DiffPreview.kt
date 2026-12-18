package com.deskone.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.DiffLineType
import com.deskone.core.model.FileDiff
import com.deskone.theme.LocalDeskPalette

@Composable
fun CompactDiffPreview(
    diff: FileDiff?,
    modifier: Modifier = Modifier,
    maxLines: Int = 80,
) {
    if (diff == null) return
    val palette = LocalDeskPalette.current
    if (diff.isBinary) {
        Box(
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(palette.low)
                .padding(10.dp),
        ) { Text("二进制文件变更", color = palette.textMuted, fontSize = 11.sp) }
        return
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, palette.subtle, RoundedCornerShape(8.dp))
            .background(palette.lowest),
    ) {
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column(Modifier.padding(vertical = 4.dp)) {
                diff.lines.take(maxLines).forEach { line ->
                    val bg = when (line.type) {
                        DiffLineType.ADDED -> palette.diffAddBg
                        DiffLineType.DELETED -> palette.diffDelBg
                        DiffLineType.CONTEXT -> Color.Transparent
                    }
                    val fg = when (line.type) {
                        DiffLineType.ADDED -> palette.cdp
                        DiffLineType.DELETED -> palette.danger
                        DiffLineType.CONTEXT -> palette.textSecondary
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = when (line.type) { DiffLineType.ADDED -> "+"; DiffLineType.DELETED -> "-"; else -> " " },
                            color = fg,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(14.dp),
                        )
                        Text(
                            text = line.text,
                            color = if (line.type == DiffLineType.CONTEXT) palette.textSecondary else palette.textPrimary,
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
                if (diff.lines.size > maxLines) {
                    Text(
                        text = "… 另有 ${diff.lines.size - maxLines} 行差异",
                        color = palette.textMuted,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}