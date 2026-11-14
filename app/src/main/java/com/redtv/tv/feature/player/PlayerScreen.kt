package com.redtv.tv.feature.player

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.redtv.tv.core.spider.PlaybackGate
import com.redtv.tv.core.di.rememberAppContainer
import com.redtv.tv.core.util.CertTrust
import com.redtv.tv.core.util.PerfLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 快进步长（秒），对齐主流 TV 端左右键跳读 */
private const val SKIP_SEC = 15

/** 连按合并窗口：最后一次左右键之后静默这么久才一次性跳到位（长按自动Repeat也并成一次）；电视端优先跟手，别再放大 */
internal const val SKIP_MERGE_MS = 300L

/** 提示气泡最短停留：瞬跳也要来得及看清，不至于闪一下 */
internal const val FLASH_MIN_MS = 600L

/** 提示气泡最长停留：线路卡住迟迟不恢复播放时，也不能一直压着画面 */
internal const val FLASH_MAX_MS = 2_500L

/** 下架提示在本页停留时长：够读完一句话，又不至于让人以为页面卡死 */
internal const val GONE_REDIRECT_MS = 1_500L

/** 全剧播完的提示停留时长：够读完"本剧已看完"，再自己退回上一页；期间老人按键就归他接管 */
internal const val FINISH_REDIRECT_MS = 3_000L

/** 所有线路判死的提示停留时长：够读完那句「正在退回详情页」再走；期间按【确定】仍可原地重试全部线路 */
private const val ALL_LINES_DEAD_REDIRECT_MS = 3_000L

/** 播放中途连续缓冲达到该秒数视为线路撑不住，按失败处理触发自动换线 */
internal const val STALL_SWITCH_SEC = 10

/** 间歇性卡顿：滑动窗口内累计缓冲达到该秒数同样触发自动换线（CDN 半速供给时每次缓冲<10s，旧看门狗永远抓不到） */
internal const val STALL_WINDOW_SEC = 120
internal const val STALL_CUM_SWITCH_SEC = 25

/** 连续播放多少秒算"看得稳"，此时才顺手触发一轮采集 */
internal const val STABLE_PLAY_SEC = 30

/** 起播后第一次落进度的延迟：翻两分钟就退出的片也要在"继续观看"里找得回来（原先要等满 15 秒才有第一条） */
internal const val FIRST_REPORT_MS = 5_000L

/** 首条之后每隔这么久跟一次进度 */
internal const val REPORT_INTERVAL_MS = 15_000L

/** 卡顿诊断日志 TAG：logcat -s PlayerStall 可完整复盘每次缓冲时长与换线原因 */
internal const val STALL_TAG = "PlayerStall"

/** 起播尝试埋点：一条线路一次，设备轮按这个 tag 直读探测耗时与是否被取消 */
private const val PLAY_START_TAG = "PlayStart"

/**
 * 播放页的编排层：状态收集、生命周期、返回处理、起播/换线副作用与埋点留在这里，
 * 渲染细节交给 [PlayerSurface] / [PlayerOsd] / [PlayerLinePanel] / [PlayerErrorPanel]，
 * 其余副作用与运行时可变量交给 [PlayerSession] 那一组。
 *
 * 起播的 `LaunchedEffect` 与卡顿/起播两条 PerfLog 读数刻意留在本文件：
 * 设备轮验收直接按 `PlayStart` / `PlayerStall` 两个 TAG 读 logcat。
 */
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
        factory = PlayerViewModel.factory(rememberAppContainer(), videoId, episodeIndex, resumeSec, lineKey)
    )
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val player = rememberPlayer(context)
    // 每次进页面一份：与改前那些 remember { mutableStateOf(...) } 的生命周期完全相同
    val session = remember { PlayerSession(episodeIndex, lineKey) }
    val focusRequester = remember { FocusRequester() }

    // OSD 状态（对齐腾讯/爱奇艺TV端：按键呼出、播放5秒后自动隐藏、暂停常驻）。
    // 这两格留在主函数里是因为返回键守卫测试要求逐字出现 `controlsVisible`。
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableLongStateOf(0L) }

    fun poke() {
        PlaybackGate.onInteraction()
        controlsVisible = true
        interactionTick = System.nanoTime()
    }

    fun flash(text: String) {
        session.flashText = text
        session.flashTick = System.nanoTime()
        poke()
    }

    /**
     * 三条判死路径（报错/卡顿/起播超时）的唯一出口：先复核播放器此刻是不是其实已经播上了。
     * 返回 false 表示这条线其实还活着，不该烧掉。
     * 留在主函数是因为 `PerfLog.i(STALL_TAG` 读数必须留在 PlayerScreen.kt（release 验收锚点）。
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

    // 两段式返回：先收起控制层，再退出（主流TV端约定）。判据与 OSD 渲染守卫共用：
    // 错误页/加载中/下架页没有可见控制层，第一键必须直接退出，不能空转一次。
    BackHandler {
        if (PlayerBackPlan.osdShown(controlsVisible, state.streamUrl, state.errorMessage)) {
            controlsVisible = false
        } else {
            onBack()
        }
    }

    PlayerLifecycleEffects(
        player, session, viewModel, lifecycleOwner, focusRequester, onPoke = { poke() }
    )

    PlayerPlaybackEffects(
        player = player,
        state = state,
        session = session,
        viewModel = viewModel,
        onFailLine = { reason, resume, cause -> failLine(reason, resume, cause) }
    )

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
        session.activeEpisodeIndex = state.episodeIndex
        session.activeLineKey = state.lineKey
        session.skip.cancel()
        session.pendingSeekMs = null
        session.resumeSeekSec = state.resumeSec
        session.everReady = false
        // 换集＝新的一格：上一集的暂停意图和"已看完"收尾都不能带过来
        session.userPaused = false
        session.seriesEnded = false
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
            if (session.everReady) return@LaunchedEffect
        }
        failLine("起播超时${limit / 1000}s", state.resumeSec)
    }

    PlayerReportEffects(player, state, session, context, viewModel)

    PlayerOsdEffects(
        state = state,
        session = session,
        player = player,
        viewModel = viewModel,
        controlsVisible = controlsVisible,
        interactionTick = interactionTick,
        onHideOsd = { controlsVisible = false },
        onShowOsd = { controlsVisible = true },
        onGone = onGone,
        onBack = onBack
    )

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

    // 全屏按键接管：老人无需找焦点，方向键/中键直接操作（preview 先于一切子组件）
    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // 片尾那几秒里老人一按键就说明他要自己接管，别再把他送走
                session.seriesEnded = false
                when (event.key) {
                    Key.DirectionCenter, Key.Spacebar,
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { session.togglePlay(state, player, viewModel) { poke() }; true }

                    Key.DirectionLeft, Key.MediaRewind, Key.MediaSkipBackward -> { session.seekBy(-SKIP_SEC, player, state.streamUrl) { flash(it) }; true }
                    Key.DirectionRight, Key.MediaFastForward, Key.MediaSkipForward -> { session.seekBy(SKIP_SEC, player, state.streamUrl) { flash(it) }; true }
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
        PlayerSurface(player = player)

        PlayerOsd(
            state = state,
            osdShown = PlayerBackPlan.osdShown(controlsVisible, state.streamUrl, state.errorMessage),
            buffering = session.buffering,
            seriesEnded = session.seriesEnded,
            userPaused = session.userPaused,
            playing = session.playing,
            positionMs = session.positionMs,
            durationMs = session.durationMs,
            pendingSeekMs = session.pendingSeekMs,
            flashText = session.flashText
        )

        PlayerLinePanel(notice = state.notice)

        PlayerErrorPanel(
            state = state,
            onRetry = { session.retryOnce(state, viewModel) { poke() } }
        )
    }
}

/** 起播类型探测的进程内单例：无状态，探针用默认（走 HttpClient） */
private val streamProbe = StreamProbe()
