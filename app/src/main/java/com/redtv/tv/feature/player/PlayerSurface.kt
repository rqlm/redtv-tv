package com.redtv.tv.feature.player

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * 视频画面分区：ExoPlayer 实例与承载它的 PlayerView。
 *
 * 为什么单独一格：PlayerView 与播放器配置是页面里唯一直接碰 Surface 的部分，
 * 起播/换线逻辑只通过 [ExoPlayer] 接口与它交互；拆开后主 Composable 只负责接线，
 * 也方便以后替换渲染实现（比如改用 SurfaceView 或 Compose 播放器）。
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun rememberPlayer(context: Context): ExoPlayer = remember {
    // 上游 CDN 实测 89–363KB/s：默认 15s/50s 缓冲在弱线上一抖就断流，加深到 30s/60s 换取抗抖余量（800kbps 下约 6MB，TV 内存可承受）
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 30_000,
            /* maxBufferMs = */ 60_000,
            /* bufferForPlaybackMs = */ 500,
            /* bufferForPlaybackAfterRebufferMs = */ 5_000
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
    ExoPlayer.Builder(context)
        .setLoadControl(loadControl)
        .build()
        .apply { playWhenReady = true }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlayerSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = {
            // useController=false：media3 控制条会吞 BACK 键导致退出穿透，OSD 全部自建
            PlayerView(it).apply {
                useController = false
                isFocusable = false
                isFocusableInTouchMode = false
            }
        },
        update = { it.player = player },
        // 离开播放页时断开，免得 PlayerView 还攥着 ExoPlayer/Surface 直到 dispose
        onRelease = { it.player = null },
        modifier = modifier.fillMaxSize()
    )
}
