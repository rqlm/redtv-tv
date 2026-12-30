package com.redtv.tv.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.redtv.tv.R
import com.redtv.tv.ui.components.tvGlass
import com.redtv.tv.ui.theme.LoadingIndicator
import com.redtv.tv.ui.theme.MotionOverlay
import com.redtv.tv.ui.theme.RedtvTokens
import com.redtv.tv.ui.theme.reveal

/**
 * OSD 控制层：顶部片名/集数、中部的缓冲与暂停提示、底部进度条与遥控器说明，
 * 外加快进/换集的操作反馈气泡。
 *
 * 是否显示控制层由调用方按 `PlayerBackPlan.osdShown` 算好后传 [osdShown]：
 * 返回键守卫测试要求那条判据留在 PlayerScreen.kt 里，并保证 BACK 与渲染共用同一个条件。
 * 本分区自己的 Box 只为让 `align` 可用，不铺任何底色。
 */
@Composable
internal fun PlayerOsd(
    state: PlayerUiState,
    osdShown: Boolean,
    buffering: Boolean,
    seriesEnded: Boolean,
    userPaused: Boolean,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    pendingSeekMs: Long?,
    flashText: String,
) {
    val narrow = LocalConfiguration.current.screenWidthDp < 740
    val short = LocalConfiguration.current.screenHeightDp < 450
    Box(Modifier.fillMaxSize().padding(
        horizontal = if (narrow) 12.dp else RedtvTokens.PageHorizontal,
        vertical = if (short) 8.dp else 24.dp
    )) {
        MotionOverlay(if (osdShown) state else null, Modifier.align(Alignment.TopStart), -1) { shown ->
            Row(
                modifier = Modifier.tvGlass().padding(horizontal = 22.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = shown.title,
                    style = if (narrow) MaterialTheme.typography.titleSmall else MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).reveal(shown.title)
                )
                val label = remember(shown) { episodeLabel(shown) }
                Text(label, Modifier.reveal(label), color = RedtvTokens.Ivory, style = MaterialTheme.typography.labelMedium)
            }
        }
        val status = when {
            !osdShown -> null
            buffering -> R.string.player_loading
            seriesEnded -> R.string.player_series_ended
            userPaused && !playing -> R.string.player_paused
            else -> null
        }
        MotionOverlay(status, Modifier.align(Alignment.Center)) { message ->
            Row(
                modifier = Modifier.tvGlass().padding(horizontal = 32.dp, vertical = if (short) 6.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (message == R.string.player_loading) {
                    LoadingIndicator(modifier = Modifier.size(34.dp), color = RedtvTokens.CrimsonText)
                }
                Text(
                    stringResource(message), Modifier.reveal(message),
                    style = if (short) MaterialTheme.typography.titleSmall else MaterialTheme.typography.displaySmall,
                    color = Color.White
                )
            }
        }
        val time = if (osdShown) (pendingSeekMs ?: positionMs) to durationMs else null
        MotionOverlay(time, Modifier.align(Alignment.BottomCenter), 1) { (position, duration) ->
            PlaybackBar(position, duration, Modifier)
        }
        PlayerLinePanel(state.episodeIssue ?: state.notice, flashText, Modifier.align(Alignment.TopCenter).padding(top = if (short) 62.dp else 88.dp))
    }
}

@Composable
private fun PlaybackBar(shownMs: Long, durationMs: Long, modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().tvGlass(RoundedCornerShape(24.dp))
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val style = (if (LocalConfiguration.current.screenWidthDp < 740)
                MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleLarge)
                .copy(fontFeatureSettings = "tnum")
            val elapsed = remember(shownMs / 1000) { fmtTime(shownMs) }
            Text(elapsed, style = style, color = Color.White)
            LinearProgressIndicator(
                progress = { if (durationMs > 0) (shownMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = RedtvTokens.CrimsonText,
                trackColor = Color.White.copy(alpha = 0.14f)
            )
            val duration = remember(durationMs / 1000) { fmtTime(durationMs) }
            Text(duration, Modifier.reveal(duration), style = style, color = RedtvTokens.Ivory)
        }
        RemoteHints()
    }
}

/** 属于同一块浮层的遥控器说明，不创建额外焦点。 */
@Composable
private fun RemoteHints() {
    val compact = LocalConfiguration.current.screenWidthDp < 740
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 24.dp, Alignment.CenterHorizontally)
    ) {
        for (hint in listOf(R.string.player_hint_center, R.string.player_hint_seek, R.string.player_hint_episode)) {
            Text(
                stringResource(hint), color = RedtvTokens.Ivory,
                style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                modifier = if (compact) Modifier.weight(1f) else Modifier
            )
        }
    }
}

/**
 * OSD 的高频状态读取入口（P1-A 重组边界）。
 *
 * [PlayerSession] 的进度字段（[PlayerSession.positionMs] / [PlayerSession.durationMs] 等）由
 * [PlayerPlaybackEffects] 每 500ms 写入一次。若 [PlayerScreen] 主组合直接读这些字段再逐个传进
 * [PlayerOsd]，整页会按 500ms 节奏持续重组。这里把读取全部收在本函数内部：[PlayerScreen] 只传
 * 稳定的 [session] 引用与低频的 [osdShown]，高频变化只让本函数与 [PlayerOsd] 重组，不波及主组合。
 *
 * [PlayerOsd] 的签名保持不变（其 Compose 测试直接用显式入参驱动），本函数只做"读取 + 转交"。
 */
@Composable
internal fun PlayerOsdHost(
    session: PlayerSession,
    state: PlayerUiState,
    osdShown: Boolean,
) {
    // 隐藏时不订阅每 500ms 更新的进度，仍允许独立快进气泡唤起绘制。
    PlayerOsd(
        state = state,
        osdShown = osdShown,
        buffering = session.buffering,
        seriesEnded = session.seriesEnded,
        userPaused = session.userPaused,
        playing = session.playing,
        positionMs = if (osdShown) session.positionMs else 0L,
        durationMs = if (osdShown) session.durationMs else 0L,
        pendingSeekMs = session.pendingSeekMs,
        flashText = session.flashText
    )
}

private fun fmtTime(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}
