package com.mio.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.mio.dsh.AgentBackendAuthView
import com.mio.dsh.QuotaWindow
import com.mio.theme.LocalDeskPalette
import com.mio.theme.DeskType

private val QuotaWindow.hours get() = when (name.lowercase()) {
    "5h", "five_hour", "fivehour" -> 5
    "weekly", "7d", "seven_day", "sevenday" -> 168
    else -> Int.MAX_VALUE
}

internal fun relevantWindows(rows: List<QuotaWindow>, model: String?): List<QuotaWindow> {
    if (model == null) return rows
    return rows.filter {
        when {
            it.group.isBlank() -> true
            it.group.contains("gemini", true) -> model.contains("gemini", true)
            it.group.contains("claude", true) -> model.contains("claude", true) || model.contains("gpt", true)
            else -> model.contains(it.group, true)
        }
    }.sortedBy { it.hours }.take(1)
}

@Composable
internal fun QuotaView(auth: AgentBackendAuthView?, model: String? = null) {
    if (auth?.auth != "ok") return
    val palette = LocalDeskPalette.current
    val compact = model != null
    val rows = relevantWindows(auth.windows, model)
    val balance = auth.balance
    if (rows.isEmpty() && balance.isNullOrBlank() && compact) return
    Column(Modifier.fillMaxWidth().padding(if (compact) 8.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (!balance.isNullOrBlank()) Text("余额 $balance", color = palette.textSecondary, fontSize = DeskType.caption)
        else if (rows.isEmpty()) Text("暂未获取到额度", color = palette.textMuted, fontSize = DeskType.caption)
        rows.groupBy { it.group }.forEach { (group, windows) ->
            if (!compact && group.isNotBlank()) Text(when {
                group.contains("gemini", true) -> "Gemini 模型"
                group.contains("claude", true) -> "Claude 和 GPT 模型"
                else -> group
            }, fontSize = DeskType.caption, color = palette.textPrimary)
            windows.forEach { window ->
                val left = window.remaining
                val color = if (left < 15) palette.approval else palette.cdp
                val title = when (window.hours) {
                    5 -> if (compact) "5h" else "5 小时额度"
                    168 -> if (compact) "每周" else "每周额度"
                    else -> window.name
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), color = palette.textSecondary, fontSize = DeskType.caption)
                    Text("剩余 $left%  ", color = color, fontSize = DeskType.caption)
                    Canvas(Modifier.size(14.dp)) {
                        val stroke = Stroke(2.dp.toPx())
                        drawCircle(palette.subtle, style = stroke)
                        drawArc(color, -90f, left * 3.6f, false, style = stroke)
                    }
                }
                if (!compact && window.reset > 0) {
                    val minutes = ((window.reset - System.currentTimeMillis()) / 60000).coerceAtLeast(0)
                    val time = when {
                        minutes >= 1440 -> "${minutes / 1440} 天 ${minutes / 60 % 24} 小时"
                        minutes >= 60 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
                        else -> "$minutes 分钟"
                    }
                    Text("$time 后重置", color = palette.textMuted, fontSize = DeskType.micro)
                }
            }
        }
    }
}
