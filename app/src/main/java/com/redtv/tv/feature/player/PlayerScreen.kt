package com.redtv.tv.feature.player

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.redtv.tv.core.data.WatchProgressRules
import com.redtv.tv.core.player.HlsAdSkimmer
import com.redtv.tv.core.spider.CollectScheduler
import com.redtv.tv.core.spider.PlaybackGate
import com.redtv.tv.core.util.CertTrust
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.GoneHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import com.redtv.tv.core.util.PerfLog

/** 快进步长（秒），对齐主流 TV 端左右键跳读 */
private const val SKIP_SEC = 15

/** 连按合并窗口：最后一次左右键之后静默这么久才一次性跳到位（长按自动Repeat也并成一次）；电视端优先跟手，别再放大 */
private const val SKIP_MERGE_MS = 300L

/** 提示气泡最短停留：瞬跳也要来得及看清，不至于闪一下 */
private const val FLASH_MIN_MS = 600L

/** 提示气泡最长停留：线路卡住迟迟不恢复播放时，也不能一直压着画面 */
private const val FLASH_MAX_MS = 2_500L

/** 下架提示在本页停留时长：够读完一句话，又不至于让人以为页面卡死 */
private const val GONE_REDIRECT_MS = 1_500L

/** 全剧播完的提示停留时长：够读完"本剧已看完"，再自己退回上一页；期间老人按键就归他接管 */
private const val FINISH_REDIRECT_MS = 3_000L

/** 所有线路判死的提示停留时长：够读完那句「正在退回详情页」再走；期间按【确定】仍可原地重试全部线路 */
private const val ALL_LINES_DEAD_REDIRECT_MS = 3_000L

/** 播放中途连续缓冲达到该秒数视为线路撑不住，按失败处理触发自动换线 */
private const val STALL_SWITCH_SEC = 10

/** 间歇性卡顿：滑动窗口内累计缓冲达到该秒数同样触发自动换线（CDN 半速供给时每次缓冲<10s，旧看门狗永远抓不到） */
private const val STALL_WINDOW_SEC = 120
private const val STALL_CUM_SWITCH_SEC = 25

/** 连续播放多少秒算"看得稳"，此时才顺手触发一轮采集 */
private const val STABLE_PLAY_SEC = 30

/** 起播后第一次落进度的延迟：翻两分钟就退出的片也要在"继续观看"里找得回来（原先要等满 15 秒才有第一条） */
private const val FIRST_REPORT_MS = 5_000L

/** 首条之后每隔这么久跟一次进度 */
private const val REPORT_INTERVAL_MS = 15_000L

/** 卡顿诊断日志 TAG：logcat -s PlayerStall 可完整复盘每次缓冲时长与换线原因 */
private const val STALL_TAG = "PlayerStall"

/** 起播尝试埋点：一条线路一次，设备轮按这个 tag 直读探测耗时与是否被取消 */
private const val PLAY_START_TAG = "PlayStart"

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    videoId: Long,
    episodeIndex: Int,
    resumeSec: Int,
    lineKey: String?,
    onBack: () -> Unit,
    onGone: () -> Unit = {},
    viewModel: PlayerViewModel = viewModel(
        key = "player-$videoId",
        factory = PlayerViewModel.factory(videoId, episodeIndex, resumeSec, lineKey)
    )
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val player = remember {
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

    // OSD 状态（对齐腾讯/爱奇艺TV端：按键呼出、播放5秒后自动隐藏、暂停常驻）
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    // 「已暂停」只能由这一格决定：isPlaying 在片尾换集、缓冲前后同样是 false，拿它当依据就会
    // 在根本没人按暂停的时候打出大字，还因为 OSD 只在 playing 时隐藏而常驻不消。
    var userPaused by remember { mutableStateOf(false) }
    // 最后一集放完：提示"本剧已看完"，够读完再自动退回上一页
    var seriesEnded by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var everReady by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    // 续播/换线的落点先记着：setMediaSource 之后时长还未知，这时 seek 可能越过片尾被当成播完
    var resumeSeekSec by remember { mutableIntStateOf(0) }
    // 播放器真正挂着的那一格：切集后 state.episodeIndex 立刻变成新集，而播放器要等新流落到
    // setMediaSource 才换过去。进度上报按这组值记账，不能按"用户想去的那一集"
    var activeEpisodeIndex by remember { mutableIntStateOf(episodeIndex) }
    var activeLineKey by remember { mutableStateOf(lineKey) }
    var flashText by remember { mutableStateOf("") }
    // 每次出提示都自增：文案常和上一次相同，只拿 flashText 当 key 的话计时不会重排
    var flashTick by remember { mutableLongStateOf(0L) }
    // 左右键连按先攒在这里，静默够久才落一次 seek
    val skip = remember { SkipAccumulator() }
    var skipTick by remember { mutableLongStateOf(0L) }
    // 连按期间进度条要立刻指向落点（seek 还没落地，播放器位置仍停在原处）
    var pendingSeekMs by remember { mutableStateOf<Long?>(null) }
    // 源站拼进流里的中插广告时间窗（毫秒），空表表示没探到或本条不是 HLS
    var adWindows by remember { mutableStateOf<List<LongRange>>(emptyList()) }
    val adSkipped = remember { mutableSetOf<LongRange>() }
    val focusRequester = remember { FocusRequester() }

    fun poke() {
        PlaybackGate.onInteraction()
        controlsVisible = true
        interactionTick = System.nanoTime()
    }

    fun flash(text: String) {
        flashText = text
        flashTick = System.nanoTime()
        poke()
    }

    /**
     * 错误页的重试只有这一个出口：遥控器【确定】与屏幕上的「重试」按钮都走这里。
     * 两条路各写一份迟早会漂移（比如只补了一边的 poke）。
     */
    fun retryOnce() {
        viewModel.play(state.episodeIndex, state.resumeSec)
        poke()
    }

    fun togglePlay() {
        if (state.errorMessage != null) {
            retryOnce()
            return
        } else if (player.isPlaying) {
            player.pause()
            userPaused = true
        } else {
            player.play()
            userPaused = false
        }
        poke()
    }

    fun seekBy(sec: Int) {
        if (state.streamUrl == null) return
        // 气泡报的是累计要跳的总跨度，让用户边按边看到自己攒到了哪儿
        flash(skipFlashText(skip.press(player.currentPosition, sec)))
        pendingSeekMs = skip.peekAt(player.duration.coerceAtLeast(0L))
        skipTick = System.nanoTime()
    }

    /**
     * 三条判死路径（报错/卡顿/起播超时）的唯一出口：先复核播放器此刻是不是其实已经播上了。
     * 返回 false 表示这条线其实还活着，不该烧掉。
     */
    fun failLine(reason: String, resumeSec: Int, cause: Throwable? = null): Boolean {
        if (!shouldAbandonLine(player.playbackState == Player.STATE_READY, player.isPlaying)) {
            PerfLog.i(STALL_TAG, "判死复核：线路已在播放，忽略换线[$reason]")
            return false
        }
        Log.w(STALL_TAG, "触发换线: [$reason] 续播点${resumeSec}s")
        viewModel.onPlaybackFailed(resumeSec, CertTrust.isTrustFailure(cause))
        return true
    }

    /**
     * 把播放器当前位置落库，时机守卫留给调用方：周期上报要求此刻真的在播（卡住时位置不动，
     * 写进去只是白刷一次列表），退出路径见 reportOnExit。
     */
    fun reportWatched() {
        viewModel.reportProgress(
            positionSec = (player.currentPosition.coerceAtLeast(0L) / 1000).toInt(),
            durationSec = (player.duration.coerceAtLeast(0L) / 1000).toInt(),
            episodeIndex = activeEpisodeIndex,
            lineKey = activeLineKey
        )
    }

    /**
     * 退出与切后台时的落库守卫：只看 everReady——这一集到底有没有真正播过。
     * 拿瞬时的 isPlaying/READY 守这道门，等于"卡在缓冲里退出＝刚才那几分钟白看"，
     * 而弱线播着播着就进缓冲正是本片的常态。已播完的不报：片尾那一条 100% 的进度已由
     * onPlaybackStateChanged 里的补写负责，这里再报只是把同一个位置重写一遍。
     */
    fun reportOnExit() {
        if (everReady && player.playbackState != Player.STATE_ENDED) reportWatched()
    }

    // 两段式返回：先收起控制层，再退出（主流TV端约定）。判据与 OSD 渲染守卫共用：
    // 错误页/加载中/下架页没有可见控制层，第一键必须直接退出，不能空转一次。
    BackHandler {
        if (PlayerBackPlan.osdShown(controlsVisible, state.streamUrl, state.errorMessage)) {
            controlsVisible = false
        } else {
            onBack()
        }
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // 采集让路闸门：在本页期间采集只走"按键静默且不缓冲"的缝隙，离开页面立即解除限制
    DisposableEffect(Unit) {
        PlaybackGate.watchStarted()
        onDispose { PlaybackGate.watchStopped() }
    }

    // 生命周期绑定：切后台暂停并落进度，回前台继续；离开页面释放
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    reportOnExit()
                    player.pause()
                }

                Lifecycle.Event.ON_START -> {
                    if (player.playbackState != Player.STATE_ENDED) player.playWhenReady = true
                    poke()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(player) {
        onDispose {
            reportOnExit()
            player.release()
        }
    }

    // 播放状态 + 自动续播下一集 + 播放失败自动换源
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                PlaybackGate.onBuffering(buffering)
                if (playbackState == Player.STATE_ENDED && !viewModel.onNextEpisode()) {
                    seriesEnded = true
                    // 看到片尾即算看完：补落一条 100% 的进度。不写的话这一部到底算不算看完，
                    // 全凭周期上报有没有恰好撞过 85%——而退出路径（reportOnExit）是刻意跳过 ENDED 的。
                    WatchProgressRules.endOfSeriesPoint(
                        (player.duration.coerceAtLeast(0L) / 1000).toInt()
                    )?.let { (positionSec, durationSec) ->
                        viewModel.reportProgress(
                            positionSec, durationSec,
                            episodeIndex = activeEpisodeIndex, lineKey = activeLineKey
                        )
                    }
                }
                if (playbackState == Player.STATE_READY) {
                    everReady = true
                    durationMs = player.duration.coerceAtLeast(0L)
                    // 到这里新线路的时长才可信：只在续播点仍落在片长内时落一次，避免旧续播点把新线路顶到片尾
                    resumeSeekTargetMs(resumeSeekSec, player.duration)?.let {
                        player.seekTo(it)
                        positionMs = it
                    }
                    resumeSeekSec = 0
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // 报错后 currentPosition 可能是 TIME_UNSET；不夹一下，/1000 再 toInt() 会翻成正的 1511828489，续播点直接甩到片尾
                failLine(
                    "播放器报错 ${error.errorCodeName}",
                    (player.currentPosition.coerceAtLeast(0L) / 1000).toInt(),
                    error.cause
                )
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 播放中途缓冲监控：连续≥10s＝线路撑不住；120s 窗口内累计≥25s＝间歇性卡顿拖死体验。两者均按失败处理触发自动换线，并打点日志供事后诊断
    LaunchedEffect(state.streamUrl) {
        if (state.streamUrl == null) return@LaunchedEffect
        var stalledSec = 0
        var cumStallSec = 0
        var windowSec = 0
        var episodeSec = 0
        var episodeCount = 0
        var totalStallSec = 0L
        while (isActive) {
            delay(1_000)
            if (!everReady || !player.playWhenReady) {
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
                    if (!failLine(reason, (player.currentPosition.coerceAtLeast(0L) / 1000).toInt())) {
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

    // 起播：后缀能定类型就不探测；探测与看门狗共用一条线路的总预算（最坏 19 秒，改前 39.4 秒）
    LaunchedEffect(state.streamUrl) {
        val url = state.streamUrl ?: return@LaunchedEffect
        val dsFactory = DefaultDataSource.Factory(context)
        // 线路入口可能是 m3u8（服务端 200+x-mpegURL）也可能是直连 mp4（302 到 /seg），喂错解析器就是黑屏
        val probed = withContext(Dispatchers.IO) { streamProbe.kind(url) }
        val mediaItem = MediaItem.fromUri(url)
        val mediaSource = if (probed.kind == StreamKind.HLS) {
            HlsMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
        }
        player.setMediaSource(mediaSource)
        // 从这里起播放器挂的是 state 里的这一集这一线：进度上报按它记账
        activeEpisodeIndex = state.episodeIndex
        activeLineKey = state.lineKey
        skip.cancel()
        pendingSeekMs = null
        resumeSeekSec = state.resumeSec
        everReady = false
        // 换集＝新的一格：上一集的暂停意图和"已看完"收尾都不能带过来
        userPaused = false
        seriesEnded = false
        player.prepare()
        poke()
        val spentMs = android.os.SystemClock.elapsedRealtime() - state.routeStartAtMs
        val limit = PlayStartBudget.startTimeoutMs(spentMs)
        PerfLog.i(
            PLAY_START_TAG,
            "起播尝试 kind=${probed.kind} 探测${probed.probeMs}ms/${probed.attempts}次 " +
                "线路已花${spentMs}ms 看门狗${limit}ms"
        )
        var waited = 0L
        while (waited < limit) {
            delay(PlayStartBudget.START_POLL_MS)
            waited += PlayStartBudget.START_POLL_MS
            if (everReady) return@LaunchedEffect
        }
        failLine("起播超时${limit / 1000}s", state.resumeSec)
    }

    // 中插广告时间窗：错开首帧再后台解析播放表（广告最早也在第 6 分钟，不赶时间，也别跟起播抢带宽）
    LaunchedEffect(state.streamUrl) {
        adWindows = emptyList()
        adSkipped.clear()
        val url = state.streamUrl ?: return@LaunchedEffect
        delay(2_000)
        val windows = withContext(Dispatchers.IO) { HlsAdSkimmer.fetchAdWindowsMs(url) }
        if (windows.isNotEmpty()) Log.i(HlsAdSkimmer.TAG, "本集中插广告 ${windows.size} 段: ${windows.joinToString { "${it.first / 1000}-${it.last / 1000}s" }}")
        adWindows = windows
    }

    // 进度条刷新 + 广告跳过：位置一进入广告窗就落到窗口末尾，缓冲已提前 30~60s 所以是瞬跳
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(500)
            val pos = player.currentPosition.coerceAtLeast(0L)
            val isPlaying = player.isPlaying
            AdSkipGuard.decide(pos, isPlaying, adWindows, adSkipped)?.let { win ->
                player.seekTo(win.last + AdSkipGuard.LAND_OFFSET_MS)
                adSkipped.add(win)
                Log.i(HlsAdSkimmer.TAG, "跳过中插广告 ${win.first / 1000}-${win.last / 1000}s")
            }
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val dur = player.duration
            if (dur > 0) durationMs = dur
        }
    }

    // 播放中 5 秒无操作自动隐藏 OSD；暂停时常驻
    LaunchedEffect(controlsVisible, playing, interactionTick) {
        if (controlsVisible && playing && state.streamUrl != null) {
            delay(5_000)
            controlsVisible = false
        }
    }

    // 连按合并：最后一次按键静默够久才一次性跳到位，中途播放器继续前进也不影响跨度（落点记在首拍）
    LaunchedEffect(skipTick) {
        if (skipTick == 0L) return@LaunchedEffect
        delay(SKIP_MERGE_MS)
        skip.commitAt(player.duration.coerceAtLeast(0L))?.let {
            player.seekTo(it)
            // 落点先顶上位置，等播放器的 currentPosition 追上来再交还，否则进度条会闪回原位
            positionMs = it
        }
        pendingSeekMs = null
    }

    // 操作提示气泡：停够让人看清的时间后，一恢复播放就立刻收掉；卡着不播放时最多压 FLASH_MAX_MS
    LaunchedEffect(flashTick) {
        if (flashText.isEmpty()) return@LaunchedEffect
        delay(FLASH_MIN_MS)
        var waited = FLASH_MIN_MS
        while (buffering && waited < FLASH_MAX_MS) {
            delay(100)
            waited += 100
        }
        flashText = ""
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

    // 需求#5（2026-11-01）：所有线路逐条判死，这一页再待着也没有能按的东西——读完那句提示就退回详情页，
    // 换集、换源、重选都在那里做。判据只能用这一格，不能用 errorMessage：断网（等网络恢复还要用这一页）
    // 和「本集暂无其他线路」（线路是活的）也带错误文案，照它退等于把还能看的场面踢成"这一部打不开"。
    // 这三秒里按【确定】算截胡：play() 重新发牌会把这一格关回去，等待协程随键值变化被取消。
    LaunchedEffect(state.noPlayableLine) {
        if (state.noPlayableLine) {
            delay(ALL_LINES_DEAD_REDIRECT_MS)
            onBack()
        }
    }

    // 全剧放完：同样别把人留在黑屏上，让他读完"本剧已看完"再走（按键能截胡，见 onPreviewKeyEvent）
    LaunchedEffect(seriesEnded) {
        if (!seriesEnded) return@LaunchedEffect
        controlsVisible = true
        delay(FINISH_REDIRECT_MS)
        onBack()
    }

    // 进度上报：起播 5 秒先落一条，之后每 15 秒跟一次（只等 15 秒的话，翻两分钟就退出的片根本留不下痕）
    LaunchedEffect(state.streamUrl, state.episodeIndex) {
        if (state.streamUrl == null) return@LaunchedEffect
        delay(FIRST_REPORT_MS)
        var firstTick = true
        while (isActive) {
            when (FirstReportPlan.action(firstTick, player.isPlaying)) {
                FirstReportPlan.Action.REPORT -> reportWatched()
                FirstReportPlan.Action.WARN_BUFFERING ->
                    Log.w(STALL_TAG, "首报5秒未在播：本集暂无进度留痕（判据 isPlaying=false，未起播与暂停同判）")
                FirstReportPlan.Action.SKIP -> Unit
            }
            firstTick = false
            delay(REPORT_INTERVAL_MS)
        }
    }

    // 看得稳了才顺手采集：连续播放满 30 秒（中途卡顿即重新计时）才排一轮工单，节流交给 CollectScheduler
    LaunchedEffect(state.streamUrl) {
        if (state.streamUrl == null) return@LaunchedEffect
        var stableSec = 0
        while (isActive && stableSec < STABLE_PLAY_SEC) {
            delay(1_000)
            stableSec = if (player.isPlaying) stableSec + 1 else 0
        }
        if (isActive) CollectScheduler.scheduleIfIdle(context)
    }

    // 全屏按键接管：老人无需找焦点，方向键/中键直接操作（preview 先于一切子组件）
    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // 片尾那几秒里老人一按键就说明他要自己接管，别再把他送走
                seriesEnded = false
                when (event.key) {
                    Key.DirectionCenter, Key.Spacebar,
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { togglePlay(); true }

                    Key.DirectionLeft, Key.MediaRewind, Key.MediaSkipBackward -> { seekBy(-SKIP_SEC); true }
                    Key.DirectionRight, Key.MediaFastForward, Key.MediaSkipForward -> { seekBy(SKIP_SEC); true }
                    Key.DirectionUp, Key.MediaPrevious -> {
                        flash(if (viewModel.onPrevEpisode()) "上一集" else "已经是第一集")
                        true
                    }
                    Key.DirectionDown, Key.MediaNext -> {
                        flash(if (viewModel.onNextEpisode()) "下一集" else "已经是最后一集")
                        true
                    }
                    else -> false
                }
            }
    ) {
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
            modifier = Modifier.fillMaxSize()
        )

        if (PlayerBackPlan.osdShown(controlsVisible, state.streamUrl, state.errorMessage)) {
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
                        text = "加载中…",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            } else if (seriesEnded) {
                Text(
                    text = "本剧已看完",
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
                    text = "已暂停",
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
                    text = "遥控器：确定＝暂停/播放　左/右＝快退/快进15秒　上/下＝换集",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 操作反馈气泡（快进/换集）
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

        // 自动换源提示（醒目常驻 3 秒）
        state.notice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 110.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xE6000000))
                    .padding(horizontal = 30.dp, vertical = 14.dp)
            )
        }

        val errorMessage = state.errorMessage
        // 整页铺不透明底：这两页都不再看这一路流了，透出定格帧就会被读成"正常播放时弹提示"
        if (state.videoGone) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                GoneHint(title = state.goneTitle)
            }
        } else if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "按遥控器【确定】键将重试全部线路",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    Spacer(Modifier.height(16.dp))
                    BigButton(text = "重试", onClick = { retryOnce() })
                }
            }
        } else if (state.isLoading) {
            Text(
                text = "正在为您找片源…",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

private fun fmtTime(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

/** 起播类型探测的进程内单例：无状态，探针用默认（走 HttpClient） */
private val streamProbe = StreamProbe()
