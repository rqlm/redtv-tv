package com.redtv.tv.feature.player

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.redtv.tv.R
import androidx.compose.ui.unit.sp

/**
 * OSD 控制层：顶部片名/集数、中部的缓冲与暂停提示、底部进度条与按键说明，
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
    Box(modifier = Modifier.fillMaxSize()) {
        if (osdShown) {
            // 顶部：片名 + 集数
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                    .padding(horizontal = 32.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 1
                )
                Text(
                    text = episodeLabel(state),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            // 中部：缓冲中（快进/起播）给加载画面，只有用户主动暂停才提示"已暂停"
            if (buffering) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 28.dp, vertical = 18.dp)
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.secondary,
                        strokeWidth = 4.dp,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = stringResource(R.string.player_loading),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            } else if (seriesEnded) {
                Text(
                    text = stringResource(R.string.player_series_ended),
                    style = MaterialTheme.typography.displaySmall,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 28.dp, vertical = 10.dp)
                )
            } else if (userPaused && !playing) {
                Text(
                    text = stringResource(R.string.player_paused),
                    style = MaterialTheme.typography.displaySmall,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 28.dp, vertical = 10.dp)
                )
            }

            // 底部：进度条 + 时间 + 按键说明
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .padding(horizontal = 32.dp, vertical = 20.dp)
            ) {
                // 连按期间显示要跳去的落点，落地后交还播放器真实位置
                val shownMs = pendingSeekMs ?: positionMs
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtTime(shownMs), fontSize = 26.sp, color = Color.White)
                    Spacer(Modifier.width(16.dp))
                    LinearProgressIndicator(
                        progress = { if (durationMs > 0) (shownMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        color = MaterialTheme.colorScheme.secondary,
                        trackColor = Color.White.copy(alpha = 0.25f)
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(fmtTime(durationMs), fontSize = 26.sp, color = Color.White)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.player_remote_hint),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 操作反馈气泡（快进/换集）：不受控制层显隐影响，收起 OSD 后仍要能看见
        if (flashText.isNotEmpty()) {
            Text(
                text = flashText,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 110.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 26.dp, vertical = 10.dp)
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
    PlayerOsd(
        state = state,
        osdShown = osdShown,
        buffering = session.buffering,
        seriesEnded = session.seriesEnded,
        userPaused = session.userPaused,
        playing = session.playing,
        positionMs = session.positionMs,
        durationMs = session.durationMs,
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
