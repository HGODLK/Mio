package com.deskone.ui.office

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deskone.core.model.OfficeDocument
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 音频预览：系统 MediaPlayer 直接读取本地文件流式播放，不把整个文件载入内存。
 * 播放/暂停、拖动进度条 seek、当前位置/总时长、文件名与可读错误提示；切换文件、退出预览或离开页签时释放播放器。
 */
@Composable
fun AudioDocumentPreview(document: OfficeDocument.Audio, modifier: Modifier = Modifier) {
    // 以绝对路径为 key：在同一预览位置切换音频时重建全部播放状态，旧播放器先释放再加载新文件。
    key(document.absolutePath) { AudioPreviewContent(document, modifier) }
}

@Composable
private fun AudioPreviewContent(document: OfficeDocument.Audio, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var attempt by remember { mutableIntStateOf(0) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(-1L) }
    var error by remember { mutableStateOf<String?>(null) }

    fun togglePlay() {
        val mp = player ?: return
        if (!ready || error != null) return
        runCatching {
            if (playing) {
                mp.pause()
                playing = false
                positionMs = mp.currentPosition.toLong().coerceAtLeast(0L)
            } else {
                // 已播到结尾再点播放：从头重播。
                if (durationMs > 0L && positionMs >= durationMs) {
                    mp.seekTo(0)
                    positionMs = 0L
                }
                mp.start()
                playing = true
            }
        }.onFailure { failure ->
            playing = false
            error = "无法控制音频播放：${failure.message?.takeIf { it.isNotBlank() } ?: "播放器状态异常"}"
        }
    }

    fun seekTo(targetMs: Long) {
        val mp = player ?: return
        if (!ready || error != null) return
        val clamped = targetMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        runCatching { mp.seekTo(clamped.toInt()) }
            .onSuccess { positionMs = clamped }
            .onFailure { failure ->
                playing = false
                error = "无法跳转音频进度：${failure.message?.takeIf { it.isNotBlank() } ?: "播放器状态异常"}"
            }
    }

    // 播放器生命周期只跟当前文件和重试次数绑定：onDispose 中先停止再 reset/release，避免切换文件后后台继续出声。
    DisposableEffect(document.absolutePath, attempt) {
        ready = false
        playing = false
        buffering = false
        positionMs = 0L
        durationMs = -1L
        error = null
        var released = false
        val created = runCatching { MediaPlayer() }
        val mediaPlayer = created.getOrNull()
        if (mediaPlayer == null) {
            ready = false
            playing = false
            buffering = false
            error = "无法初始化音频播放器：${created.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "系统媒体服务不可用"}"
            onDispose { }
        } else {
            player = mediaPlayer
            try {
                mediaPlayer.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                mediaPlayer.setDataSource(document.absolutePath)
                mediaPlayer.setOnPreparedListener { mp ->
                    if (!released && player === mp) {
                        ready = true
                        playing = false
                        buffering = false
                        durationMs = runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(0).toLong()
                        positionMs = 0L
                    }
                }
                mediaPlayer.setOnCompletionListener { mp ->
                    if (!released && player === mp) {
                        playing = false
                        buffering = false
                        positionMs = durationMs.coerceAtLeast(0L)
                    }
                }
                mediaPlayer.setOnErrorListener { mp, what, extra ->
                    if (!released && player === mp) {
                        ready = false
                        playing = false
                        buffering = false
                        error = describeMediaError(what, extra)
                    }
                    // 返回 true 消费错误，避免系统再走默认完成回调或弹出不可控提示。
                    true
                }
                mediaPlayer.setOnInfoListener { mp, what, _ ->
                    when {
                        released || player !== mp -> false
                        what == MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                            buffering = true
                            true
                        }
                        what == MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                            buffering = false
                            true
                        }
                        else -> false
                    }
                }
                mediaPlayer.prepareAsync()
            } catch (failure: Throwable) {
                ready = false
                playing = false
                buffering = false
                error = "无法打开音频文件：${failure.message?.takeIf { it.isNotBlank() } ?: "文件不可读或格式不受支持"}"
                runCatching { mediaPlayer.release() }
                if (player === mediaPlayer) player = null
            }
            onDispose {
                released = true
                releaseMediaPlayer(mediaPlayer)
            }
        }
    }

    // 主线程进度刷新：仅在已就绪且正在播放时轮询，暂停/出错/完成时协程随 key 变化自动取消。
    LaunchedEffect(player, ready, playing, error) {
        val mp = player
        if (mp == null || !ready || !playing || error != null) return@LaunchedEffect
        while (isActive) {
            val current = runCatching { mp.currentPosition }.getOrNull()
            if (current != null && current >= 0) positionMs = current.toLong()
            if (durationMs <= 0L) {
                runCatching { mp.duration }.getOrNull()?.takeIf { it > 0 }?.let { durationMs = it.toLong() }
            }
            delay(200L)
        }
    }

    // 进入后台时暂停（不释放，回前台可继续）；离开预览时的释放由上面的 DisposableEffect 负责。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                val mp = player
                if (mp != null && playing) {
                    runCatching { if (mp.isPlaying) mp.pause() }
                    playing = false
                    runCatching { positionMs = mp.currentPosition.toLong().coerceAtLeast(0L) }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 多窗小尺寸下卡片可纵向滚动，避免播放控件被裁掉；空间充足时保持垂直居中。
    BoxWithConstraints(modifier.fillMaxSize().background(palette.lowest)) {
        val viewportHeight = maxHeight
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().heightIn(min = viewportHeight).padding(16.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(palette.base).border(1.dp, palette.border, RoundedCornerShape(20.dp))
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(palette.accentSoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = palette.accent, modifier = Modifier.size(30.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = document.fileName,
                        color = palette.textPrimary,
                        fontSize = DeskType.title,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "音频 · ${formatMediaFileSize(document.sizeBytes)} · ${document.mimeType}",
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(14.dp))
                    val failure = error
                    if (failure != null) {
                        MediaErrorNotice(message = failure, onRetry = { attempt++ }, modifier = Modifier.fillMaxWidth())
                    } else {
                        MediaTransportControls(
                            playing = playing,
                            ready = ready,
                            durationMs = durationMs,
                            positionMs = positionMs,
                            onPlayPause = { togglePlay() },
                            onSeek = { seekTo(it) },
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when {
                                !ready -> "正在加载音频…"
                                buffering -> "缓冲中…"
                                playing -> "正在播放"
                                durationMs > 0L && positionMs >= durationMs -> "播放完毕，点击播放可重播"
                                else -> "已暂停"
                            },
                            color = palette.textMuted,
                            fontSize = DeskType.caption,
                        )
                    }
                }
            }
        }
    }
}

/** 按 MediaPlayer 状态机尽量安全地停止并释放；任何一步异常都继续执行后续释放。 */
private fun releaseMediaPlayer(player: MediaPlayer) {
    runCatching { if (player.isPlaying) player.stop() }
    runCatching { player.reset() }
    runCatching { player.release() }
}
