package com.redtv.tv.feature.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.CollectSchedulePort
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.PlaybackPort
import com.redtv.tv.core.data.VideoGoneException
import com.redtv.tv.core.player.EpisodeStep
import com.redtv.tv.core.player.adjacentEpisode
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.core.util.LogSafe
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class PlayerViewModel(
    private val repository: LocalRepository,
    videoId: Long,
    episodeIndex: Int,
    resumeSec: Int,
    lineKey: String?,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val policy: PlayerPolicy = PlayerPolicy.DEFAULT,
    private val noticed: AppNoticer,
    private val playback: PlaybackPort,
    private val collectSchedule: CollectSchedulePort,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            videoId = videoId,
            episodeIndex = episodeIndex,
            resumeSec = resumeSec,
            lineKey = lineKey?.takeIf { it.isNotBlank() }
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    /**
     * 单条线路的失败记录：判死 + 失败计数 + 退避冷却截止。三格原本各存一份，
     * prune 要手工对账三个容器，极易出现"判死表里有、冷却表里没有"的错配；
     * 合并为一条记录后状态同源，换线/重试时整体 clear 即复位。
     */
    private data class LineFailure(
        val count: Int,
        val cooldownUntilMs: Long,
    )

    /** 一轮内已经请求过的线路即使冷却到期也不能重试。 */
    private val attemptedLines = mutableSetOf<String>()

    /** 跨轮仍在冷却的线路。 */
    private val lineFailures = mutableMapOf<String, LineFailure>()

    /** 最近一次向后端降权上报的时间，避免同一线路失败刷屏连打 */
    private val lastLineFailAtMs = mutableMapOf<String, Long>()
    // 退避/冷却/上报节流的字面量原先散落为私有字段，现收敛到 policy（见 PlayerPolicy.DEFAULT），
    // 默认值与线上无差异，仅在需要差异化配置时由调用方注入。
    /** 详情是否读到过：false 时 play() 要先补读一次，否则错误页【重试】永远对着空线路发牌 */
    private var detailLoaded = false

    /** 补读详情是否已在进行：门控分支期间 errorMessage 不清空（要等 playOnCurrentLine），错误页会一直挂着，
     *  而遥控器【确定】没有节流——连按会各自 launch 一个 fetchDetail，重复烧本地读并重复发牌 */
    private var detailFetching = false

    /** 上报活在独立 IO scope 里（不随 viewModelScope 取消），退出/切后台的最后一报不丢；
     *  协程请求结束自然收尾，无长驻任务即无泄漏 */
    private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        viewModelScope.launch {
            // 先拿详情定线路（导航显式选择的优先，其次上次记忆的），再发牌起播
            // 详情没读到（下架除外，它自己走下架页）就不起播：空线路下发牌必败，
            // 换线候选又是空，最后只会落一句"所有线路都无法播放"，把真正失败的"读详情"盖掉
            if (fetchDetail()) play(episodeIndex, resumeSec)
        }
    }

    /** 读详情并定线。返回 false = 这次没拿到可播详情（下架走下架页，其他失败置错误态），调用方不得起播 */
    private suspend fun fetchDetail(): Boolean {
        // videoId 只是构造参数不是属性，成员函数里只能从状态取（与 playOnCurrentLine 同一口径）
        val id = _uiState.value.videoId
        val result = repository.getDetail(id)
        if (result.exceptionOrNull() is VideoGoneException) {
            // 首页渲染之后条目才被打成墓碑（"继续观看"卡片是直接进播放器的）：
            // 线路列表注定为空，逐条试线和"重试"都救不回来，说清去向退回首页
            val title = repository.getTitle(id)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    videoGone = true,
                    goneTitle = title,
                    errorMessage = "该内容已下架",
                    failureState = PlayerFailureState.VIDEO_GONE
                )
            }
            noticed.notifyVideoGone(title)
            return false
        }
        val detail = result.getOrNull()
        if (detail == null) {
            // 非下架类失败：错误发生在"读详情"这一步。文案走同一套分类（断网仍优先于异常类型），
            // 换线用尽那句留不到这里；同时摘流并一次牌都不发——连降权上报也不发，这条线一次都没真试过播
            abandonWith(result.exceptionOrNull(), "影片信息读取失败，请稍后重试或返回重新选片", failure = PlayerFailureState.UNKNOWN)
            return false
        }
        detailLoaded = true
        val preferred = _uiState.value.lineKey ?: detail.resumeLineKey
        val line = detail.lines.firstOrNull { it.lineKey == preferred }
            ?: detail.lines.firstOrNull()
        _uiState.update {
            it.copy(
                title = detail.title,
                lines = detail.lines,
                lineKey = line?.lineKey ?: it.lineKey,
                episodes = line?.episodes ?: it.episodes
            )
        }
        return true
    }

    /**
     * 错误态落地的**唯一函数**：置 isLoading=false、摘流（最后一条判死了必须摘——留着旧流，弱网下它可能缓过来继续播，
     * 错误页就压在正常画面上；摘了流，UI 的 streamUrl==null 守卫也能挡住后续重复判死）、按同一套分类出 errorMessage。
     * 两处调用只差要分类的异常与兜底文案：读详情失败传该次异常（断网仍优先于异常类型），线路全部判死传 null、留那句换线指引。
     * [failure] 在远端失败状态机里给出 UI 的结构化出口（[PlayerUiState.failureState]），与 errorMessage 并行维护。
     * 断网由 onPlaybackFailed 记录续播点并摘流。
     */
    private fun abandonWith(
        error: Throwable?,
        fallback: String,
        failure: PlayerFailureState? = null
    ) {
        val message = ErrorClassifier.classify(error, NetworkMonitor.currentOnline(), fallback)
        // 终态错误页原先在 logcat 里一个字都不留，事后拿到用户截图无法定帧；这里是它唯一的出口
        Log.w(TAG, "落终态错误页: $message")
        _uiState.update {
            it.copy(
                isLoading = false,
                streamUrl = null,
                errorMessage = message,
                notice = null,
                episodeIssue = null,
                canRetry = true,
                failureState = failure
            )
        }
    }

    /** 用户主动起播/切集/重试：失败线路记录清零，每条线路都再给一次机会 */
    fun play(episodeIndex: Int, resumeSec: Int = 0) {
        attemptedLines.clear()
        lineFailures.clear()
        lastLineFailAtMs.clear()
        if (!detailLoaded) {
            // 错误页【重试】与遥控器【确定】的唯一入口：详情从没读到过就先重读一次
            // （断网恢复后这条路要真能起播），读失败时 fetchDetail 自己置错误态、不起播
            if (detailFetching) return
            // 置位必须在 launch 之前、同步做：main 调度器不是 immediate，第二个按键进来时
            // 协程还没跑过，只在体内置位的话守卫形同虚设
            detailFetching = true
            viewModelScope.launch {
                try {
                    if (fetchDetail()) playOnCurrentLine(episodeIndex, resumeSec)
                } finally {
                    // 读失败时错误页仍在，复位后下一次【确定】还能再试；
                    // 不能借 isLoading 做这个守卫——那会把错误页顶成"正在为您找片源…"，UI 就变了
                    detailFetching = false
                }
            }
            return
        }
        playOnCurrentLine(episodeIndex, resumeSec)
    }

    internal fun onPrevEpisode() = moveEpisode(forward = false)

    internal fun onNextEpisode() = moveEpisode(forward = true)

    private fun moveEpisode(forward: Boolean): EpisodeMove {
        val s = _uiState.value
        return when (val step = s.lines.adjacentEpisode(s.episodeIndex, s.lineKey, forward)) {
            EpisodeStep.Edge -> {
                _uiState.update { it.copy(episodeIssue = null) }
                EpisodeMove.EDGE
            }
            EpisodeStep.Gap, EpisodeStep.Conflict -> {
                val reason = if (step == EpisodeStep.Gap) "集数不连续" else "集号有冲突"
                _uiState.update { it.copy(episodeIssue = "$reason，按【返回】选集") }
                EpisodeMove.CHOOSE
            }
            is EpisodeStep.Target -> {
                val line = step.line
                val notice = if (line.lineKey != s.lineKey) {
                    "第${step.index}集已切换到线路${s.lines.indexOf(line) + 1}"
                } else null
                _uiState.update { it.copy(lineKey = line.lineKey, episodes = line.episodes, notice = notice) }
                play(step.index)
                EpisodeMove.MOVED
            }
        }
    }

    fun clearEpisodeIssue() {
        _uiState.update { it.copy(episodeIssue = null) }
    }

    /** 播放器报错 / 黑屏超时回调：自动切换到下一条线路续播；断网时逐条换线必然全败，直接报网络错误 */
    fun onPlaybackFailed(resumeSec: Int, certRejected: Boolean = false) {
        val s = _uiState.value
        if (s.isLoading || s.streamUrl == null || s.errorMessage != null) return
        if (!NetworkMonitor.currentOnline()) {
            // 断网也先把失败点落成续播点：这条路不换线，不落的话用户等网络恢复按【重试】，
            // 用的还是起播时那个点，断网前的几分钟全白看
            markFailure(
                PlayerFailureState.OFFLINE,
                reason = "当前网络异常",
                retryHint = "请检查网络后重试",
                canRetry = true
            )
            _uiState.update {
                it.copy(
                    isLoading = false, resumeSec = resumeSec, streamUrl = null,
                    notice = null, episodeIssue = null, errorMessage = ErrorClassifier.OFFLINE_MSG
                )
            }
            return
        }
        // 失败点要先落成续播点：线路全部试完时不会走 playOnCurrentLine，状态里留着旧值，用户按"重试"就从头播了
        _uiState.update { it.copy(resumeSec = resumeSec) }
        switchToNextLine(s.episodeIndex, resumeSec, certRejected)
    }

    /** 连续播放达标后才允许再次尝试早先的线路，迟到的旧流回调无效。 */
    internal fun onStablePlayback(requestId: Long) {
        val state = _uiState.value
        if (state.requestId != requestId || state.streamUrl == null || state.errorMessage != null) return
        attemptedLines.clear()
        state.lineKey?.let { attemptedLines.add(it) }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    // ---- 采集侧端口（AR-03）----
    // 播放页只认 core:data 的端口：让路闸门与排单都经这里转给采集侧实现，
    // PlayerScreen/PlayerSession 不再 import spider，采集规格变化不会牵动 UI 层。

    fun onWatchStarted() = playback.watchStarted()

    fun onWatchStopped() = playback.watchStopped()

    fun onBuffering(active: Boolean) = playback.onBuffering(active)

    fun onInteraction() = playback.onInteraction()

    fun scheduleCollectIfIdle(context: Context) = collectSchedule.scheduleIfIdle(context)

    /**
     * 进度上报。默认按当前状态记账；切集/换线期间状态已经指向新目标，而播放器还挂在旧流上，
     * 这段时间的上报必须由调用方显式传入播放器实际绑定的那一格，否则旧集的位置会记到新集头上。
     */
    fun reportProgress(
        positionSec: Int,
        durationSec: Int,
        reportAtMs: Long = System.currentTimeMillis(),
        episodeIndex: Int = _uiState.value.episodeIndex,
        lineKey: String? = _uiState.value.lineKey
    ) {
        val s = _uiState.value
        reportScope.launch {
            repository.reportProgress(s.videoId, episodeIndex, positionSec, durationSec, lineKey, reportAtMs)
        }
    }

    /** 发牌纪元：每次起播/切集/换线/重试自增。响应回来时纪元已被顶掉就说明用户已经换了目标，
     *  迟到的成功不许写进 streamUrl，迟到的失败更不许替新目标换线 */
    private var playRequestEpoch = 0L

    private fun playOnCurrentLine(
        episodeIndex: Int,
        resumeSec: Int,
        routeStartAtMs: Long = clock()
    ) {
        val epoch = ++playRequestEpoch
        val requestedLine = _uiState.value.lineKey
        if (requestedLine != null) attemptedLines.add(requestedLine)
        _uiState.update {
            it.copy(
                episodeIndex = episodeIndex, resumeSec = resumeSec, isLoading = true,
                errorMessage = null, episodeIssue = null, streamUrl = null, routeStartAtMs = routeStartAtMs,
                requestId = epoch,
                // 重新发牌就清掉上一轮的失败状态展示，把换线提示交给这次实际结果
                failureState = null,
                failureReason = null,
                retryHint = null,
                canRetry = false
            )
        }
        viewModelScope.launch {
            repository.requestPlay(
                videoId = _uiState.value.videoId,
                episodeIndex = episodeIndex,
                lineKey = requestedLine
            )
                .onSuccess { playInfo ->
                    if (epoch != playRequestEpoch) return@onSuccess
                    // 中7: 播放地址协议校验——CMS 下发的播放地址若为明文 http://,
                    // 拒绝直连(明文通道,内容能看到也记不实),不写 streamUrl、按换线处理;
                    // 日志走 LogSafe.url 只留主机,不落明文。
                    if (playInfo.playUrl.startsWith("http://")) {
                        Log.w(TAG, "播放地址明文 http:// 被拒: ${LogSafe.url(playInfo.playUrl)} 线路=${_uiState.value.lineKey}")
                        _uiState.update { it.copy(isLoading = false, streamUrl = null) }
                        switchToNextLine(episodeIndex, resumeSec)
                        return@onSuccess
                    }
                    // 地址到手还没有出画，不能重置本轮尝试记录。
                    _uiState.update {
                        it.copy(streamUrl = playInfo.playUrl, isLoading = false, resumeSec = resumeSec)
                    }
                }
                .onFailure {
                    if (epoch != playRequestEpoch) return@onFailure
                    // 发牌失败同样视为该线不可用，继续自动换源。
                    // 全部线路试完时 switchToNextLine 已经写好准确文案（还带断网分类），
                    // 这里不能再覆盖成"获取播放地址失败"——那句会把"换线路重试"的指引冲掉
                    switchToNextLine(episodeIndex, resumeSec)
                }
        }
    }

    /** 标记当前线路失败并上报后端降权，切到下一条可用线路；全部试完返回 false */
    private fun switchToNextLine(episodeIndex: Int, resumeSec: Int, certRejected: Boolean = false): Boolean {
        val s = _uiState.value
        val failed = s.lineKey
        val now = clock()
        pruneExpiredLineCooldown(now)
        if (failed != null) {
            // 远端线路退避：失败次数递增 -> 指数冷却窗（封顶 5 分钟），冷却期内不自动再选这条线
            val failCount = (lineFailures[failed]?.count ?: 0) + 1
            val backoff = computeLineBackoffMs(failCount)
            lineFailures[failed] = LineFailure(failCount, now + backoff)
            Log.w(TAG, "线路进入退避加速冷却: $failed 已失败${failCount}次 冷却${backoff / 1000}秒")
            reportLineFailIfNeeded(failed, now, certRejected)
        }
        val candidates = s.lines.filter { it.lineKey !in attemptedLines && it.lineKey !in lineFailures }
        val next = candidates.firstOrNull { line ->
            line.episodes.any { it.episodeIndex == episodeIndex }
        }
        if (next == null) {
            // 候选为空才是"所有线路都试完了"；候选还在、只是它们都没有这一集时，
            // 报"所有线路都无法播放"会把方向指错（用户只会反复重试同一个死点）
            val allDead = candidates.isEmpty()
            val fallback = if (allDead) {
                "本集所有线路暂时无法播放"
            } else {
                "本集暂无其他线路可播，请按返回键返回选集"
            }
            Log.w(TAG, "换线终止: 集=$episodeIndex 候选线路=${candidates.size} 已尝试=${attemptedLines.size} 文案=$fallback")
            abandonWith(null, fallback, failure = if (allDead) PlayerFailureState.ALL_LINES_FAILED else null)
            return false
        }
        val lineNo = s.lines.indexOf(next) + 1
        _uiState.update {
            it.copy(
                lineKey = next.lineKey,
                episodes = next.episodes,
                notice = if (failed != null) "该线路无法播放，已自动切换到线路$lineNo" else "正在切换到线路$lineNo",
                failureState = PlayerFailureState.LINE_FAILED,
                failureReason = "当前线路异常，正在切换",
                retryHint = "已自动切换到下一条线路",
                canRetry = false
            )
        }
        playOnCurrentLine(episodeIndex, resumeSec)
        return true
    }

    /** 线路失败退避：第一次失效冷却 [PlayerPolicy.lineFailBackoffBaseMs]（30s），之后指数加倍、封顶 [PlayerPolicy.lineFailBackoffMaxMs]（5 分钟） */
    private fun computeLineBackoffMs(failCount: Int): Long {
        val exponential = policy.lineFailBackoffBaseMs * (1L shl ((failCount - 1).coerceAtMost(4)))
        return exponential.coerceAtMost(policy.lineFailBackoffMaxMs)
    }

    private fun pruneExpiredLineCooldown(now: Long) {
        val expired = lineFailures.filterValues { it.cooldownUntilMs <= now }.keys
        for (lineKey in expired) {
            lineFailures.remove(lineKey)
        }
    }

    /** 同一线路的降权上报独立节流。 */
    private fun reportLineFailIfNeeded(lineKey: String, now: Long, certRejected: Boolean = false) {
        val lastAt = lastLineFailAtMs[lineKey]
        if (lastAt == null || now - lastAt >= policy.lineFailReportCooldownMs) {
            reportScope.launch { repository.reportLineFail(_uiState.value.videoId, lineKey, certRejected) }
            lastLineFailAtMs[lineKey] = now
        }
    }

    /**
     * 换线中途的失败状态写入（不摘流、不覆盖 errorMessage）：远端统一失败状态机给 UI 的结构化提示通道。
     */
    private fun markFailure(
        state: PlayerFailureState,
        reason: String,
        retryHint: String,
        canRetry: Boolean
    ) {
        _uiState.update {
            it.copy(
                failureState = state,
                failureReason = reason,
                retryHint = retryHint,
                canRetry = canRetry
            )
        }
    }

    companion object {
        private const val TAG = "PlayerStall"
        fun factory(
            container: AppContainer,
            videoId: Long,
            episodeIndex: Int,
            resumeSec: Int,
            lineKey: String?
        ) = viewModelFactory {
            initializer {
                PlayerViewModel(
                    container.repository, videoId, episodeIndex, resumeSec, lineKey,
                    noticed = container.noticed,
                    playback = container.playback,
                    collectSchedule = container.collectSchedule
                )
            }
        }
    }
}
