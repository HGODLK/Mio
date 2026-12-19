package com.deskone.ui.office

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deskone.core.model.OfficeDocument
import com.deskone.theme.DarkPalette
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.ProvideUiScaleDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File

/** 进入/退出全屏时在内嵌与全屏两个播放器实例之间交接的进度；只存数值，不持有任何播放器或视图。 */
private class VideoHandoff {
    var positionMs: Long = 0L
    var playing: Boolean = false
}

/** 标记当前 VideoStage 是否已离开组合，避免释放后仍排队的播放器回调改写交接进度或界面状态。 */
private class VideoStageToken {
    var disposed: Boolean = false
}

/**
 * 视频预览：系统 VideoView 直接解码本地文件，不把整个文件载入内存。
 * 支持播放/暂停、拖动进度条 seek、当前位置/总时长、错误提示与全屏；切换文件、离开预览、退出全屏均释放当前播放器。
 */
@Composable
fun VideoDocumentPreview(document: OfficeDocument.Video, modifier: Modifier = Modifier) {
    // 以绝对路径为 key：切换视频时重建播放状态并释放旧播放器。
    key(document.absolutePath) { VideoPreviewContent(document, modifier) }
}

@Composable
private fun VideoPreviewContent(document: OfficeDocument.Video, modifier: Modifier) {
    var fullscreen by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // 内嵌与全屏不会同时持有播放器：切换时旧实例在 onDispose 写入最终进度并释放，新实例就绪后按交接值恢复。
    val handoff = remember { VideoHandoff() }
    val retry: () -> Unit = {
        handoff.positionMs = 0L
        handoff.playing = false
        attempt++
    }
    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            // Dialog 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
            ProvideUiScaleDensity {
                // 全屏画面固定黑底：强制使用深色设计令牌，保证亮色主题下控件和文字依然清晰。
                CompositionLocalProvider(LocalDeskPalette provides DarkPalette) {
                    key(attempt) {
                        VideoStage(
                            document = document,
                            fullscreen = true,
                            handoff = handoff,
                            onEnterFullscreen = {},
                            onExitFullscreen = { fullscreen = false },
                            onRetry = retry,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    } else {
        key(attempt) {
            VideoStage(
                document = document,
                fullscreen = false,
                handoff = handoff,
                onEnterFullscreen = { fullscreen = true },
                onExitFullscreen = {},
                onRetry = retry,
                modifier = modifier,
            )
        }
    }
}

/**
 * 单个播放器实例：内嵌时画面在上、控件和文件信息在下；全屏时画面铺满窗口、控件叠加在底部。
 * 同一实例内 fullscreen 不变；切换全屏会重建本函数并走 [VideoHandoff] 交接进度。
 */
@Composable
private fun VideoStage(
    document: OfficeDocument.Video,
    fullscreen: Boolean,
    handoff: VideoHandoff,
    onEnterFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val stageToken = remember { VideoStageToken() }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(-1L) }
    var error by remember { mutableStateOf<String?>(null) }

    fun syncHandoff() {
        handoff.positionMs = positionMs.coerceAtLeast(0L)
        handoff.playing = playing && error == null
    }

    fun refreshPosition() {
        val vv = videoView ?: return
        val current = runCatching { vv.currentPosition }.getOrNull()
        if (current != null && current >= 0) positionMs = current.toLong()
    }

    fun togglePlay() {
        val vv = videoView ?: return
        if (!ready || error != null) return
        runCatching {
            if (playing) {
                vv.pause()
                playing = false
                refreshPosition()
            } else {
                // 已播到结尾再点播放：从头重播。
                if (durationMs > 0L && positionMs >= durationMs) {
                    vv.seekTo(0)
                    positionMs = 0L
                }
                vv.start()
                playing = true
            }
        }.onFailure { failure ->
            playing = false
            error = "无法控制视频播放：${failure.message?.takeIf { it.isNotBlank() } ?: "播放器状态异常"}"
        }
        syncHandoff()
    }

    fun seekTo(targetMs: Long) {
        val vv = videoView ?: return
        if (!ready || error != null) return
        val clamped = targetMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        runCatching { vv.seekTo(clamped.toInt()) }
            .onSuccess { positionMs = clamped }
            .onFailure { failure ->
                playing = false
                error = "无法跳转视频进度：${failure.message?.takeIf { it.isNotBlank() } ?: "播放器状态异常"}"
            }
        syncHandoff()
    }

    fun enterFullscreen() {
        refreshPosition()
        syncHandoff()
        onEnterFullscreen()
    }

    fun exitFullscreen() {
        refreshPosition()
        syncHandoff()
        onExitFullscreen()
    }

    // 离开本阶段（切换文件、关闭页签、切换全屏、重试）时：先读出真实进度写回交接对象，再停止并释放 VideoView 内部播放器。
    DisposableEffect(Unit) {
        onDispose {
            stageToken.disposed = true
            val vv = videoView
            if (error == null) {
                val current = vv?.let { runCatching { it.currentPosition }.getOrNull() }
                if (current != null && current >= 0) handoff.positionMs = current.toLong()
                handoff.playing = playing
            } else {
                handoff.playing = false
            }
            runCatching { vv?.stopPlayback() }
        }
    }

    // 主线程进度刷新：仅在已就绪且正在播放时轮询，暂停/出错/完成时协程自动取消。
    LaunchedEffect(ready, playing, error, videoView) {
        if (!ready || !playing || error != null) return@LaunchedEffect
        while (isActive) {
            val vv = videoView ?: break
            val current = runCatching { vv.currentPosition }.getOrNull()
            if (current != null && current >= 0) {
                positionMs = current.toLong()
                handoff.positionMs = positionMs
            }
            delay(200L)
        }
    }

    // 进入后台时暂停（不释放，回前台可继续）；离开预览时的释放由上面的 DisposableEffect 负责。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if ((event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) && playing) {
                val vv = videoView
                if (vv != null) {
                    runCatching { if (vv.isPlaying) vv.pause() }
                    playing = false
                    runCatching { positionMs = vv.currentPosition.toLong().coerceAtLeast(0L) }
                    syncHandoff()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val failure = error
    Column(modifier.fillMaxSize().background(if (fullscreen) Color.Black else palette.lowest)) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            AndroidView(
                factory = { context ->
                    VideoView(context).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        videoView = this
                        setOnPreparedListener { mp ->
                            if (!stageToken.disposed) {
                                ready = true
                                buffering = false
                                error = null
                                val total = runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(0).toLong()
                                durationMs = total
                                val wanted = handoff.positionMs.coerceIn(0L, total)
                                val autoPlay = handoff.playing
                                positionMs = wanted
                                // 恢复上次进度；暂停状态且从头开始时跳到 1ms，让首帧画面显示出来。
                                if (wanted > 0L) runCatching { seekTo(wanted.toInt()) }
                                else if (!autoPlay) runCatching { seekTo(1) }
                                if (autoPlay) {
                                    runCatching { start() }
                                        .onSuccess { playing = true }
                                        .onFailure { startFailure ->
                                            playing = false
                                            error = "无法开始播放视频：${startFailure.message?.takeIf { it.isNotBlank() } ?: "播放器状态异常"}"
                                        }
                                } else {
                                    playing = false
                                }
                            }
                        }
                        setOnCompletionListener {
                            if (!stageToken.disposed) {
                                playing = false
                                buffering = false
                                positionMs = durationMs.coerceAtLeast(0L)
                                handoff.positionMs = positionMs
                                handoff.playing = false
                            }
                        }
                        setOnErrorListener { _, what, extra ->
                            if (!stageToken.disposed) {
                                ready = false
                                playing = false
                                buffering = false
                                error = describeMediaError(what, extra)
                                handoff.playing = false
                            }
                            // 返回 true 消费错误，避免 VideoView 再弹系统级不可控错误提示。
                            true
                        }
                        setOnInfoListener { _, what, _ ->
                            if (stageToken.disposed) false else when (what) {
                                MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                                    buffering = true
                                    true
                                }
                                MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                                    buffering = false
                                    true
                                }
                                else -> false
                            }
                        }
                        runCatching { setVideoURI(Uri.fromFile(File(document.absolutePath))) }
                            .onFailure { openFailure ->
                                if (!stageToken.disposed) {
                                    ready = false
                                    playing = false
                                    error = "无法打开视频文件：${openFailure.message?.takeIf { it.isNotBlank() } ?: "文件不可读或路径不可用"}"
                                }
                            }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (!ready && failure == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("正在加载视频…", color = Color.White.copy(alpha = 0.82f), fontSize = DeskType.caption)
                }
            }
            if (failure != null) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
                    // 错误面板叠在黑色画面上，固定用深色令牌保证对比度。
                    CompositionLocalProvider(LocalDeskPalette provides DarkPalette) {
                        MediaErrorNotice(
                            message = failure,
                            onRetry = onRetry,
                            modifier = Modifier.widthIn(max = 360.dp).padding(16.dp),
                        )
                    }
                }
            }
            if (fullscreen) {
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = document.fileName,
                        color = Color.White,
                        fontSize = DeskType.detail,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "退出全屏",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
                            .clickable { exitFullscreen() }.padding(6.dp),
                    )
                }
                if (failure == null) {
                    CompositionLocalProvider(LocalDeskPalette provides DarkPalette) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                        ) {
                            MediaTransportControls(
                                playing = playing,
                                ready = ready,
                                durationMs = durationMs,
                                positionMs = positionMs,
                                onPlayPause = { togglePlay() },
                                onSeek = { seekTo(it) },
                                trailing = {
                                    if (buffering && ready) {
                                        Text("缓冲中…", color = LocalDeskPalette.current.textMuted, fontSize = DeskType.micro)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        if (!fullscreen) {
            Column(Modifier.fillMaxWidth().background(palette.base).padding(horizontal = 14.dp, vertical = 8.dp)) {
                if (failure == null) {
                    MediaTransportControls(
                        playing = playing,
                        ready = ready,
                        durationMs = durationMs,
                        positionMs = positionMs,
                        onPlayPause = { togglePlay() },
                        onSeek = { seekTo(it) },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (buffering && ready) {
                                    Text("缓冲中…", color = palette.textMuted, fontSize = DeskType.micro)
                                }
                                Box(
                                    Modifier.size(34.dp).clip(CircleShape).background(palette.high)
                                        .clickable { enterFullscreen() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Fullscreen,
                                        contentDescription = "全屏播放",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Movie, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                    Text(
                        text = document.fileName,
                        color = palette.textPrimary,
                        fontSize = DeskType.detail,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "视频 · ${formatMediaFileSize(document.sizeBytes)} · ${document.mimeType}",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
