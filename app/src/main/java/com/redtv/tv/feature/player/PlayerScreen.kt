package com.redtv.tv.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.VideoGoneException
import com.redtv.tv.core.util.ErrorClassifier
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
    lineKey: String?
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

    /** 本集内已确认不可播的线路，自动换源时跳过 */
    private val failedLines = mutableSetOf<String>()
    /** 记录同一线路的失败次数 + 退避窗口；失败越多，下一次重试被推迟得越久 */
    private val lineFailCounts = mutableMapOf<String, Int>()
    private val lineFailCooldownUntilMs = mutableMapOf<String, Long>()
    /** 同一条线路在短时间内重复判死时，避免重复上报降权 */
    private val lastLineFailAtMs = mutableMapOf<String, Long>()
    private val lineFailReportCooldownMs = 30_000L
    private val lineFailBackoffBaseMs = 30_000L
    private val lineFailBackoffMaxMs = 300_000L

    /** 上报活在独立 IO scope 里（不随 viewModelScope 取消），退出/切后台的最后一报不丢；
     *  协程请求结束自然收尾，无长驻任务即无泄漏 */
    private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        viewModelScope.launch {
            // 先拿详情定线路（导航显式选择的优先，其次上次记忆的），再发牌起播
            val result = repository.getDetail(videoId)
            if (result.exceptionOrNull() is VideoGoneException) {
                // 首页渲染之后条目才被打成墓碑（"继续观看"卡片是直接进播放器的）：
                // 线路列表注定为空，逐条试线和"重试"都救不回来，说清去向退回首页
                val title = repository.getTitle(videoId)
                markFailure(
                    PlayerFailureState.VIDEO_GONE,
                    reason = "该内容已下架",
                    retryHint = "返回上一页继续浏览",
                    canRetry = false
                )
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        videoGone = true,
                        goneTitle = title,
                        streamUrl = null,
                        errorMessage = "该内容已下架"
                    )
                }
                ServiceLocator.notifyVideoGone(title)
                return@launch
            }
            result.onSuccess { detail ->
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
            }
            play(episodeIndex, resumeSec)
        }
    }

    /** 用户主动起播/切集/重试：失败线路记录清零，每条线路都再给一次机会 */
    fun play(episodeIndex: Int, resumeSec: Int = 0) {
        failedLines.clear()
        lineFailCounts.clear()
        lineFailCooldownUntilMs.clear()
        lastLineFailAtMs.clear()
        _uiState.update {
            it.copy(
                episodeIndex = episodeIndex,
                resumeSec = resumeSec,
                isLoading = true,
                errorMessage = null,
                streamUrl = null,
                failureState = null,
                failureReason = null,
                retryHint = null,
                canRetry = false
            )
        }
        playOnCurrentLine(episodeIndex, resumeSec)
    }

    fun onPrevEpisode() {
        val eps = _uiState.value.episodes
        val idx = eps.indexOfFirst { it.episodeIndex == _uiState.value.episodeIndex }
        if (idx > 0) play(eps[idx - 1].episodeIndex)
    }

    /** 返回 false 表示没有下一集可放了（已是最后一集，或单集条目），调用方要自己收场 */
    fun onNextEpisode(): Boolean {
        val eps = _uiState.value.episodes
        val idx = eps.indexOfFirst { it.episodeIndex == _uiState.value.episodeIndex }
        if (idx in 0 until eps.lastIndex) {
            play(eps[idx + 1].episodeIndex)
            return true
        }
        return false
    }

    /** 播放器报错 / 黑屏超时回调：自动切换到下一条线路续播；断网时逐条换线必然全败，直接报网络错误 */
    fun onPlaybackFailed(resumeSec: Int) {
        val s = _uiState.value
        if (s.isLoading || s.streamUrl == null) return
        if (!NetworkMonitor.currentOnline()) {
            markFailure(
                PlayerFailureState.OFFLINE,
                reason = "当前网络异常",
                retryHint = "请检查网络后重试",
                canRetry = true
            )
            _uiState.update { it.copy(isLoading = false, streamUrl = null) }
            return
        }
        // 失败点要先落成续播点：线路全部试完时不会走 playOnCurrentLine，状态里留着旧值，用户按"重试"就从头播了
        _uiState.update { it.copy(resumeSec = resumeSec) }
        switchToNextLine(s.episodeIndex, resumeSec)
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun reportProgress(positionSec: Int, durationSec: Int, reportAtMs: Long = System.currentTimeMillis()) {
        val s = _uiState.value
        reportScope.launch {
            repository.reportProgress(s.videoId, s.episodeIndex, positionSec, durationSec, s.lineKey, reportAtMs)
        }
    }

    private fun markFailure(
        state: PlayerFailureState,
        reason: String?,
        retryHint: String? = null,
        canRetry: Boolean = false
    ) {
        _uiState.update {
            it.copy(
                failureState = state,
                failureReason = reason,
                retryHint = retryHint,
                canRetry = canRetry,
                errorMessage = when (state) {
                    PlayerFailureState.OFFLINE -> ErrorClassifier.OFFLINE_MSG
                    PlayerFailureState.LINE_FAILED -> reason ?: "当前线路异常，正在切换"
                    PlayerFailureState.STALLED -> reason ?: "当前线路卡顿，正在切换"
                    PlayerFailureState.ALL_LINES_FAILED ->
                        "所有线路都无法播放，请稍后重试或按返回键更换线路"
                    PlayerFailureState.VIDEO_GONE -> "该内容已下架"
                    PlayerFailureState.UNKNOWN -> reason ?: "播放失败"
                }
            )
        }
    }

    private fun playOnCurrentLine(episodeIndex: Int, resumeSec: Int) {
        _uiState.update {
            it.copy(
                episodeIndex = episodeIndex,
                resumeSec = resumeSec,
                isLoading = true,
                errorMessage = null,
                streamUrl = null,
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
                lineKey = _uiState.value.lineKey
            )
                .onSuccess { playInfo ->
                    // 直连上游播放地址，无 token/stream 代理层
                    failedLines.remove(playInfo.lineKey)
                    lineFailCounts.remove(playInfo.lineKey)
                    lineFailCooldownUntilMs.remove(playInfo.lineKey)
                    _uiState.update {
                        it.copy(
                            streamUrl = playInfo.playUrl,
                            isLoading = false,
                            resumeSec = resumeSec,
                            failureState = null,
                            failureReason = null,
                            retryHint = null,
                            canRetry = false,
                            errorMessage = null
                        )
                    }
                }
                .onFailure {
                    // 发牌失败同样视为该线不可用，继续自动换源。
                    // 全部线路试完时 switchToNextLine 已经写好准确文案（还带断网分类），
                    // 这里不能再覆盖成"获取播放地址失败"——那句会把"换线路重试"的指引冲掉
                    switchToNextLine(episodeIndex, resumeSec)
                }
        }
    }

    /** 标记当前线路失败并上报后端降权，切到下一条可用线路；全部试完返回 false */
    private fun switchToNextLine(episodeIndex: Int, resumeSec: Int): Boolean {
        val s = _uiState.value
        val failed = s.lineKey
        val now = System.currentTimeMillis()
        pruneExpiredLineCooldown(now)
        if (failed != null) {
            val failCount = (lineFailCounts[failed] ?: 0) + 1
            lineFailCounts[failed] = failCount
            val backoffMs = computeLineBackoffMs(failCount)
            lineFailCooldownUntilMs[failed] = now + backoffMs
            failedLines += failed
            reportLineFailIfNeeded(failed, now)
            markFailure(
                PlayerFailureState.LINE_FAILED,
                reason = "当前线路异常，正在切换",
                retryHint = "已自动切换到下一条线路",
                canRetry = false
            )
        }
        val candidates = s.lines.filter { !isLineInCooldown(it.lineKey, now) }
        val next = candidates.firstOrNull { line ->
            line.episodes.any { it.episodeIndex == episodeIndex }
        }
        if (next == null) {
            markFailure(
                PlayerFailureState.ALL_LINES_FAILED,
                reason = "所有线路都无法播放",
                retryHint = "请稍后重试或按返回键更换线路",
                canRetry = true
            )
            _uiState.update {
                it.copy(
                    isLoading = false,
                    // 最后一条也判死了就得把流摘掉：留着它，旧流可能在弱网下缓过来继续播，
                    // 错误页就压在正常画面上了；摘了流，UI 的 streamUrl==null 守卫也能挡住后续重复判死
                    streamUrl = null,
                    errorMessage = "所有线路都无法播放，请稍后重试或按返回键更换线路"
                )
            }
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

    private fun computeLineBackoffMs(failCount: Int): Long {
        val exponential = lineFailBackoffBaseMs * (1L shl ((failCount - 1).coerceAtMost(4)))
        return exponential.coerceAtMost(lineFailBackoffMaxMs)
    }

    private fun isLineInCooldown(lineKey: String, now: Long): Boolean {
        val until = lineFailCooldownUntilMs[lineKey] ?: return false
        return now < until
    }

    private fun pruneExpiredLineCooldown(now: Long) {
        val expired = lineFailCooldownUntilMs.filterValues { it <= now }.keys
        for (lineKey in expired) {
            lineFailCooldownUntilMs.remove(lineKey)
            failedLines.remove(lineKey)
        }
    }

    private fun reportLineFailIfNeeded(lineKey: String, now: Long) {
        val lastAt = lastLineFailAtMs[lineKey]
        if (lastAt == null || now - lastAt >= lineFailReportCooldownMs) {
            reportScope.launch { repository.reportLineFail(_uiState.value.videoId, lineKey) }
            lastLineFailAtMs[lineKey] = now
        }
    }

    companion object {
        fun factory(videoId: Long, episodeIndex: Int, resumeSec: Int, lineKey: String?) = viewModelFactory {
            initializer {
                PlayerViewModel(ServiceLocator.repository, videoId, episodeIndex, resumeSec, lineKey)
            }
        }
    }
}

