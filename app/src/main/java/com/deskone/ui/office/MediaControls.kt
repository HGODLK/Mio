package com.deskone.ui.office

import android.media.MediaPlayer
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import java.util.Locale

/** 毫秒转播放时间：不足一小时为 mm:ss，超过一小时为 h:mm:ss；负值代表时长未知。 */
internal fun formatMediaTime(ms: Long): String {
    if (ms < 0L) return "--:--"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/** 媒体文件大小展示，与文档列表的字节口径保持一致。 */
internal fun formatMediaFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024f / 1024f)
}

/** 把 MediaPlayer 的错误码翻译成用户可读的中文说明；无法映射时保留错误码便于排查。 */
internal fun describeMediaError(what: Int, extra: Int): String = when {
    what == MediaPlayer.MEDIA_ERROR_SERVER_DIED -> "系统媒体服务异常，请重试或重新打开应用"
    extra == MediaPlayer.MEDIA_ERROR_IO -> "无法读取文件：文件可能已移动、删除或没有访问权限"
    extra == MediaPlayer.MEDIA_ERROR_MALFORMED -> "文件已损坏或封装格式异常，无法解码播放"
    extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED -> "系统不支持该文件的音频/视频编码或容器格式"
    extra == MediaPlayer.MEDIA_ERROR_TIMED_OUT -> "媒体加载超时，请重试"
    what == MediaPlayer.MEDIA_ERROR_NOT_VALID_FOR_PROGRESSIVE_PLAYBACK -> "文件不支持流式播放，无法端内预览"
    what == MediaPlayer.MEDIA_ERROR_UNKNOWN -> "文件格式或编码不受系统支持，无法播放"
    else -> "无法播放该文件（错误码 $what/$extra）"
}

/**
 * 音频/视频共用的播放控制条：可拖动进度条、播放/暂停按钮、当前位置/总时长，右侧可挂缓冲提示或全屏按钮。
 * 配色全部取 LocalDeskPalette；全屏视频在 Dialog 内用深色主题提供同一套控件。
 */
@Composable
internal fun MediaTransportControls(
    playing: Boolean,
    ready: Boolean,
    durationMs: Long,
    positionMs: Long,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val palette = LocalDeskPalette.current
    var dragRatio by remember { mutableStateOf<Float?>(null) }
    val totalMs = durationMs.coerceAtLeast(0L)
    val hasDuration = durationMs > 0L
    val playable = enabled && ready
    val seekable = playable && hasDuration
    val dragging = dragRatio
    val shownPosition = when {
        dragging != null -> (dragging * totalMs).toLong()
        hasDuration -> positionMs.coerceIn(0L, totalMs)
        else -> positionMs.coerceAtLeast(0L)
    }
    val progress = if (hasDuration) (shownPosition.toFloat() / totalMs).coerceIn(0f, 1f) else 0f

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Slider(
            value = progress,
            onValueChange = { value -> if (seekable) dragRatio = value.coerceIn(0f, 1f) },
            onValueChangeFinished = {
                val ratio = dragRatio
                dragRatio = null
                if (ratio != null && seekable) onSeek((ratio * totalMs).toLong())
            },
            enabled = seekable,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.strong,
                disabledThumbColor = palette.textMuted.copy(alpha = 0.4f),
                disabledActiveTrackColor = palette.textMuted.copy(alpha = 0.35f),
                disabledInactiveTrackColor = palette.subtle,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        val buttonBackground by animateColorAsState(
            if (playable) palette.accent else palette.high,
            deskTween(140),
            label = "播放按钮背景",
        )
        val buttonTint by animateColorAsState(
            if (playable) palette.onAccent else palette.textMuted.copy(alpha = 0.55f),
            deskTween(140),
            label = "播放按钮图标",
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(buttonBackground)
                    .clickable(enabled = playable, onClick = onPlayPause),
                contentAlignment = Alignment.Center,
            ) {
                // 播放/暂停图标短交叉淡化，避免就绪或切换状态时突兀跳变。
                Crossfade(targetState = playing, animationSpec = deskTween(120), label = "播放暂停图标") { isPlaying ->
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = buttonTint,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = "${formatMediaTime(shownPosition)} / ${if (hasDuration) formatMediaTime(totalMs) else "--:--"}",
                color = palette.textSecondary,
                fontSize = DeskType.caption,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

/** 媒体加载/解码失败时的可读提示：说明原因，提供重试与外部应用兜底入口提示。 */
@Composable
internal fun MediaErrorNotice(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.danger.copy(alpha = 0.10f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = palette.danger, modifier = Modifier.size(18.dp))
            Text("无法播放", color = palette.danger, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold)
        }
        Text(message, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp, textAlign = TextAlign.Center)
        Text(
            "重试",
            color = palette.accent,
            fontSize = DeskType.caption,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.accentSoft).clickable(onClick = onRetry)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
        Text(
            "也可用上方“用…打开”交给外部应用打开",
            color = palette.textMuted,
            fontSize = DeskType.micro,
            textAlign = TextAlign.Center,
        )
    }
}