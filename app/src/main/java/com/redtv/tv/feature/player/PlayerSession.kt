package com.redtv.tv.feature.player

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.redtv.tv.core.data.WatchProgressRules
import com.redtv.tv.core.player.HlsAdSkimmer
import com.redtv.tv.core.util.PerfLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 播放页运行时的可变状态与动作出口。
 *
 * 为什么单独一格：这些格子原先都是主 Composable 里的 `remember { mutableStateOf(...) }`，
 * 连同只改这几格的暂停/重试/落进度动作，把主函数撑到 680 行；它们不参与任何业务判断，
 * 原样搬进一个 remember 实例即可——仍是每个播放页一份、随组合体存活，行为与改前一致。
 *
 * OSD 可见性（controlsVisible / interactionTick）刻意没有搬进来：返回键守卫测试要求
 * PlayerScreen.kt 里出现逐字同名的 `controlsVisible`，它继续留在主函数里。
 */
internal class PlayerSession(
    initialEpisodeIndex: Int,
    initialLineKey: String?,
) {
    var playing by mutableStateOf(true)
    // 「已暂停」只能由这一格决定：isPlaying 在片尾换集、缓冲前后同样是 false，拿它当依据就会
    // 在根本没人按暂停的时候打出大字，还因为 OSD 只在 playing 时隐藏而常驻不消。
    var userPaused by mutableStateOf(false)
    var foreground = true
    // 最后一集放完：提示"本剧已看完"，够读完再自动退回上一页
    var seriesEnded by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var everReady by mutableStateOf(false)
    var hasRenderedFrame = false

    fun firstFrame(onEpisodeRendered: (Int) -> Unit) {
        if (hasRenderedFrame) return
        hasRenderedFrame = true
        onEpisodeRendered(activeEpisodeIndex)
    }
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    // 续播/换线的落点先记着：setMediaSource 之后时长还未知，这时 seek 可能越过片尾被当成播完
    var resumeSeekSec by mutableIntStateOf(0)
    // 播放器真正挂着的那一格：切集后 state.episodeIndex 立刻变成新集，而播放器要等新流落到
    // setMediaSource 才换过去。进度上报按这组值记账，不能按"用户想去的那一集"
    var activeEpisodeIndex by mutableIntStateOf(initialEpisodeIndex)
    var activeLineKey by mutableStateOf(initialLineKey)
    var flashText by mutableStateOf("")
    // 每次出提示都自增：文案常和上一次相同，只拿 flashText 当 key 的话计时不会重排
    var flashTick by mutableLongStateOf(0L)
    // 左右键连按先攒在这里，静默够久才落一次 seek
    val skip = SkipAccumulator()
    var skipTick by mutableLongStateOf(0L)
    // 连按期间进度条要立刻指向落点（seek 还没落地，播放器位置仍停在原处）
    var pendingSeekMs by mutableStateOf<Long?>(null)
    // 源站拼进流里的中插广告时间窗（毫秒），空表表示没探到或本条不是 HLS
    var adWindows by mutableStateOf<List<LongRange>>(emptyList())
    val adSkipped = mutableSetOf<LongRange>()
}

/**
 * 错误页的重试只有这一个出口：遥控器【确定】与屏幕上的「重试」按钮都走这里。
 * 两条路各写一份迟早会漂移（比如只补了一边的 poke）。
 */
internal fun PlayerSession.retryOnce(
    state: PlayerUiState,
    viewModel: PlayerViewModel,
    poke: () -> Unit,
) {
    viewModel.play(state.episodeIndex, state.resumeSec)
    poke()
}

internal fun PlayerSession.onStop(player: ExoPlayer, viewModel: PlayerViewModel) {
    foreground = false
    player.pause()
    reportOnExit(player, viewModel)
}

internal fun PlayerSession.onStart(player: ExoPlayer) {
    foreground = true
    if (!userPaused && player.playbackState != Player.STATE_ENDED) player.playWhenReady = true
}

/** 仅切集恢复默认播放意愿。同集换线要延续暂停，后台完成探测也不能冒出声音。 */
internal fun PlayerSession.bindStream(state: PlayerUiState, player: ExoPlayer) {
    if (state.episodeIndex != activeEpisodeIndex) userPaused = false
    hasRenderedFrame = false
    everReady = false
    activeEpisodeIndex = state.episodeIndex
    activeLineKey = state.lineKey
    skip.cancel()
    pendingSeekMs = null
    resumeSeekSec = state.resumeSec
    seriesEnded = false
    player.playWhenReady = foreground && !userPaused
}

internal fun PlayerSession.onMediaKey(
    key: Key,
    state: PlayerUiState,
    player: ExoPlayer,
    viewModel: PlayerViewModel,
    poke: () -> Unit,
) {
    if (state.videoGone) return
    if (state.errorMessage != null) {
        if (key != Key.MediaPause) retryOnce(state, viewModel, poke)
        return
    }
    // 缓冲与系统暂停也会令 isPlaying 变为 false，切换依据是用户意愿。
    userPaused = when (key) {
        Key.MediaPause -> true
        Key.MediaPlay -> false
        else -> !userPaused
    }
    if (userPaused) player.pause() else if (foreground) player.play()
    poke()
}

/** 未出画、尚未就绪或没有有效读数时保留本次起播点。出画以后主动回零是有效操作。 */
private fun PlayerSession.failurePositionSec(player: ExoPlayer, state: PlayerUiState): Int {
    if (!everReady || !hasRenderedFrame) return state.resumeSec
    val position = player.currentPosition
    return if (position >= 0L) (position / 1000L).toInt() else state.resumeSec
}

internal fun PlayerSession.seekBy(
    sec: Int,
    player: ExoPlayer,
    streamUrl: String?,
    flash: (String) -> Unit,
) {
    if (streamUrl == null) return
    // 气泡报的是累计要跳的总跨度，让用户边按边看到自己攒到了哪儿
    flash(skipFlashText(skip.press(player.currentPosition, sec)))
    pendingSeekMs = skip.peekAt(player.duration.coerceAtLeast(0L))
    skipTick = System.nanoTime()
}

/**
 * 把播放器当前位置落库，时机守卫留给调用方：周期上报要求此刻真的在播（卡住时位置不动，
 * 写进去只是白刷一次列表），退出路径见 reportOnExit。
 */
internal fun PlayerSession.reportWatched(player: ExoPlayer, viewModel: PlayerViewModel) {
    if (!hasRenderedFrame) return
    viewModel.reportProgress(
        positionSec = (player.currentPosition.coerceAtLeast(0L) / 1000).toInt(),
        durationSec = (player.duration.coerceAtLeast(0L) / 1000).toInt(),
        episodeIndex = activeEpisodeIndex,
        lineKey = activeLineKey
    )
}

/**
 * 退出与切后台时的落库守卫：就绪且出过画，后续缓冲也不丢进度。
 * 拿瞬时的 isPlaying/READY 守这道门，等于"卡在缓冲里退出＝刚才那几分钟白看"，
 * 而弱线播着播着就进缓冲正是本片的常态。已播完的不报：片尾那一条 100% 的进度已由
 * onPlaybackStateChanged 里的补写负责，这里再报只是把同一个位置重写一遍。
 */
internal fun PlayerSession.reportOnExit(player: ExoPlayer, viewModel: PlayerViewModel) {
    if (everReady && player.playbackState != Player.STATE_ENDED) reportWatched(player, viewModel)
}

/**
 * 焦点、采集让路闸门与播放器生命周期：这四条副作用只跟页面进出有关，与播放状态无关。
 * 从主 Composable 整段搬出，执行顺序与原文件一致。
 */
@Composable
internal fun PlayerLifecycleEffects(
    player: ExoPlayer,
    session: PlayerSession,
    viewModel: PlayerViewModel,
    lifecycleOwner: LifecycleOwner,
    focusRequester: FocusRequester,
    onPoke: () -> Unit,
) {
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // 采集让路闸门：在本页期间采集只走"按键静默且不缓冲"的缝隙，离开页面立即解除限制
    DisposableEffect(Unit) {
        viewModel.onWatchStarted()
        onDispose { viewModel.onWatchStopped() }
    }

    // 切后台暂停并落进度，回前台按用户意愿恢复；离开页面释放
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> session.onStop(player, viewModel)
                Lifecycle.Event.ON_START -> {
                    session.onStart(player)
                    onPoke()
                }

                else -> Unit
            }
        }
        session.foreground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (!session.foreground) player.pause()
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(player) {
        onDispose {
            session.reportOnExit(player, viewModel)
            player.release()
        }
    }
}

internal fun PlayerSession.playbackListener(
    player: ExoPlayer,
    viewModel: PlayerViewModel,
    onFailLine: (reason: String, resumeSec: Int, cause: Throwable?) -> Boolean,
    onEpisodeRendered: (Int) -> Unit,
): Player.Listener {
    val session = this
    return object : Player.Listener {
        override fun onRenderedFirstFrame() {
            session.firstFrame(onEpisodeRendered)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            session.playing = isPlaying
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            session.buffering = playbackState == Player.STATE_BUFFERING
            viewModel.onBuffering(session.buffering)
            if (playbackState == Player.STATE_ENDED) {
                val active = viewModel.uiState.value
                if (active.streamUrl == null || active.errorMessage != null ||
                    active.episodeIndex != session.activeEpisodeIndex || active.lineKey != session.activeLineKey
                ) return
                if (!session.hasRenderedFrame) {
                    onFailLine("线路在首帧前结束", active.resumeSec, null)
                    return
                }
                if (viewModel.onNextEpisode() != EpisodeMove.EDGE) return
                session.seriesEnded = true
                // 看到片尾即算看完：补落一条 100% 的进度。不写的话这一部到底算不算看完，
                // 全凭周期上报有没有恰好撞过 85%——而退出路径（reportOnExit）是刻意跳过 ENDED 的。
                WatchProgressRules.endOfSeriesPoint(
                    (player.duration.coerceAtLeast(0L) / 1000).toInt()
                )?.let { (positionSec, durationSec) ->
                    viewModel.reportProgress(
                        positionSec, durationSec,
                        episodeIndex = session.activeEpisodeIndex, lineKey = session.activeLineKey
                    )
                }
            }
            if (playbackState == Player.STATE_READY) {
                session.everReady = true
                session.durationMs = player.duration.coerceAtLeast(0L)
                // 到这里新线路的时长才可信：只在续播点仍落在片长内时落一次，避免旧续播点把新线路顶到片尾
                resumeSeekTargetMs(session.resumeSeekSec, player.duration)?.let {
                    player.seekTo(it)
                    session.positionMs = it
                }
                session.resumeSeekSec = 0
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val active = viewModel.uiState.value
            if (active.episodeIndex != session.activeEpisodeIndex || active.lineKey != session.activeLineKey ||
                active.streamUrl == null || active.errorMessage != null
            ) return
            onFailLine(
                "播放器报错 ${error.errorCodeName}",
                session.failurePositionSec(player, active),
                error.cause
            )
        }
    }
}

/**
 * 播放管线的副作用：监听器（自动续播/自动换源）、缓冲看门狗、摘流停机、
 * 中插广告探测与跳过、进度条刷新。起播那一条留在 PlayerScreen.kt（验收读数
 * `PerfLog.i(PLAY_START_TAG` 必须留在主文件），这里只做接线。
 */
@Composable
internal fun PlayerPlaybackEffects(
    player: ExoPlayer,
    state: PlayerUiState,
    session: PlayerSession,
    viewModel: PlayerViewModel,
    onFailLine: (reason: String, resumeSec: Int, cause: Throwable?) -> Boolean,
    onEpisodeRendered: (Int) -> Unit,
) {
    // 播放状态 + 自动续播下一集 + 播放失败自动换源
    DisposableEffect(player) {
        val listener = session.playbackListener(player, viewModel, onFailLine, onEpisodeRendered)
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 播放中途缓冲监控：连续≥10s＝线路撑不住；120s 窗口内累计≥25s＝间歇性卡顿拖死体验。两者均按失败处理触发自动换线，并打点日志供事后诊断
    LaunchedEffect(state.streamUrl, state.requestId) {
        if (state.streamUrl == null) return@LaunchedEffect
        var stalledSec = 0
        var cumStallSec = 0
        var windowSec = 0
        var episodeSec = 0
        var episodeCount = 0
        var totalStallSec = 0L
        while (isActive) {
            delay(1_000)
            if (!session.everReady || !player.playWhenReady) {
                stalledSec = 0
                if (episodeSec > 0) { PerfLog.i(STALL_TAG, "缓冲结束: ${episodeSec}s"); episodeSec = 0 }
                continue
            }
            if (player.playbackState == Player.STATE_BUFFERING) {
                stalledSec++
                episodeSec++
                cumStallSec++
                totalStallSec++
                if (stalledSec >= STALL_SWITCH_SEC || cumStallSec >= STALL_CUM_SWITCH_SEC) {
                    val reason = "连续${stalledSec}s 窗口累计${cumStallSec}s " +
                        "本集缓冲${episodeCount + 1}次 累计卡顿${totalStallSec}s"
                    if (!onFailLine(reason, session.failurePositionSec(player, state), null)) {
                        // 复核发现已经缓回来了：这条线还活着，继续盯，别把它换掉
                        stalledSec = 0
                        continue
                    }
                    return@LaunchedEffect
                }
            } else {
                if (episodeSec > 0) {
                    episodeCount++
                    PerfLog.i(STALL_TAG, "缓冲结束: 第${episodeCount}次 持续${episodeSec}s 累计卡顿${totalStallSec}s")
                    episodeSec = 0
                }
                stalledSec = 0
            }
            windowSec++
            if (windowSec >= STALL_WINDOW_SEC) {
                windowSec = 0
                cumStallSec = 0
            }
        }
    }

    // 不再使用当前流（换线 / 全部判死 / 进错误页）就立刻停机：
    // 旧流留在播放器里会继续自己缓冲，弱网上一缓过来就变成"画面正常播、上面盖一句所有线路都无法播放"
    LaunchedEffect(state.streamUrl, state.errorMessage) {
        if (state.streamUrl == null || state.errorMessage != null) player.stop()
    }

    // 中插广告时间窗：错开首帧再后台解析播放表（广告最早也在第 6 分钟，不赶时间，也别跟起播抢带宽）
    LaunchedEffect(state.streamUrl, state.requestId) {
        session.adWindows = emptyList()
        session.adSkipped.clear()
        val url = state.streamUrl ?: return@LaunchedEffect
        delay(2_000)
        val windows = withContext(Dispatchers.IO) { HlsAdSkimmer.fetchAdWindowsMs(url) }
        if (windows.isNotEmpty()) Log.i(HlsAdSkimmer.TAG, "本集中插广告 ${windows.size} 段: ${windows.joinToString { "${it.first / 1000}-${it.last / 1000}s" }}")
        session.adWindows = windows
    }

    // 进度条刷新 + 广告跳过：位置一进入广告窗就落到窗口末尾，缓冲已提前 30~60s 所以是瞬跳
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(500)
            val pos = player.currentPosition.coerceAtLeast(0L)
            val isPlaying = player.isPlaying
            AdSkipGuard.decide(pos, isPlaying, session.adWindows, session.adSkipped)?.let { win ->
                player.seekTo(win.last + AdSkipGuard.LAND_OFFSET_MS)
                session.adSkipped.add(win)
                Log.i(HlsAdSkimmer.TAG, "跳过中插广告 ${win.first / 1000}-${win.last / 1000}s")
            }
            session.positionMs = player.currentPosition.coerceAtLeast(0L)
            val dur = player.duration
            if (dur > 0) session.durationMs = dur
        }
    }
}

/**
 * 进度上报与采集时机：都挂在当前流上、都只读播放器状态。
 * 单独成组是因为起播那一条 `LaunchedEffect(state.streamUrl, state.requestId)` 必须留在主文件里（见上）。
 */
@Composable
internal fun PlayerReportEffects(
    player: ExoPlayer,
    state: PlayerUiState,
    session: PlayerSession,
    context: Context,
    viewModel: PlayerViewModel,
) {
    // 进度上报：起播 5 秒先落一条，之后每 15 秒跟一次（只等 15 秒的话，翻两分钟就退出的片根本留不下痕）
    LaunchedEffect(state.streamUrl, state.requestId) {
        if (state.streamUrl == null) return@LaunchedEffect
        delay(FIRST_REPORT_MS)
        var firstTick = true
        while (isActive) {
            when (FirstReportPlan.action(firstTick, player.isPlaying)) {
                FirstReportPlan.Action.REPORT -> session.reportWatched(player, viewModel)
                FirstReportPlan.Action.WARN_BUFFERING ->
                    Log.w(STALL_TAG, "首报5秒未在播：本集暂无进度留痕（判据 isPlaying=false，未起播与暂停同判）")
                FirstReportPlan.Action.SKIP -> Unit
            }
            firstTick = false
            delay(REPORT_INTERVAL_MS)
        }
    }

    // 同一条流有画面且连续播放 30 秒，才允许重开换线轮次并排一轮采集。
    LaunchedEffect(state.streamUrl, state.requestId) {
        if (state.streamUrl == null) return@LaunchedEffect
        awaitStablePlayback { session.hasRenderedFrame && player.isPlaying }
        viewModel.onStablePlayback(state.requestId)
        viewModel.scheduleCollectIfIdle(context)
    }
}

internal suspend fun awaitStablePlayback(playing: () -> Boolean) {
    var stableSec = 0
    while (stableSec < STABLE_PLAY_SEC) {
        delay(1_000)
        stableSec = if (playing()) stableSec + 1 else 0
    }
}

/** OSD 计时、按键反馈、下架与全剧播完后的自动跳转。线路失败由用户选择重试或返回。 */
@Composable
internal fun PlayerOsdEffects(
    state: PlayerUiState,
    session: PlayerSession,
    player: ExoPlayer,
    viewModel: PlayerViewModel,
    controlsVisible: Boolean,
    interactionTick: Long,
    onHideOsd: () -> Unit,
    onShowOsd: () -> Unit,
    onGone: () -> Unit,
    onBack: () -> Unit,
) {
    // 播放中 5 秒无操作自动隐藏 OSD；暂停时常驻
    LaunchedEffect(controlsVisible, session.playing, interactionTick) {
        if (controlsVisible && session.playing && state.streamUrl != null) {
            delay(5_000)
            onHideOsd()
        }
    }

    // 连按合并：最后一次按键静默够久才一次性跳到位，中途播放器继续前进也不影响跨度（落点记在首拍）
    LaunchedEffect(session.skipTick) {
        if (session.skipTick == 0L) return@LaunchedEffect
        delay(SKIP_MERGE_MS)
        session.skip.commitAt(player.duration.coerceAtLeast(0L))?.let {
            player.seekTo(it)
            // 落点先顶上位置，等播放器的 currentPosition 追上来再交还，否则进度条会闪回原位
            session.positionMs = it
        }
        session.pendingSeekMs = null
    }

    // 操作提示气泡：停够让人看清的时间后，一恢复播放就立刻收掉；卡着不播放时最多压 FLASH_MAX_MS
    LaunchedEffect(session.flashTick) {
        if (session.flashText.isEmpty()) return@LaunchedEffect
        delay(FLASH_MIN_MS)
        var waited = FLASH_MIN_MS
        while (session.buffering && waited < FLASH_MAX_MS) {
            delay(100)
            waited += 100
        }
        session.flashText = ""
    }

    // 手动换集遇到缺口时不要一直遮挡画面。自然结束已停播，提示留到用户操作。
    LaunchedEffect(state.episodeIssue, session.playing, interactionTick) {
        if (state.episodeIssue != null && session.playing) {
            delay(5_000)
            viewModel.clearEpisodeIssue()
        }
    }

    // 自动换源提示 3 秒后消失
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(3_000)
            viewModel.clearNotice()
        }
    }

    // 条目下架：黑屏留着也没有任何按键能救回来，读完一句话的工夫就退回首页（首页顶部有提示条接住）
    LaunchedEffect(state.videoGone) {
        if (state.videoGone) {
            delay(GONE_REDIRECT_MS)
            onGone()
        }
    }

    // 全剧放完：同样别把人留在黑屏上，让他读完"本剧已看完"再走（按键能截胡，见 onPreviewKeyEvent）
    LaunchedEffect(session.seriesEnded) {
        if (!session.seriesEnded) return@LaunchedEffect
        onShowOsd()
        delay(FINISH_REDIRECT_MS)
        onBack()
    }
}
