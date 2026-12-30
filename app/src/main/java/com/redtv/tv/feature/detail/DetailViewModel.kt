package com.redtv.tv.feature.detail

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.VideoDetailDto
import com.redtv.tv.core.data.VideoGoneException
import com.redtv.tv.core.player.LineSpeed
import com.redtv.tv.core.player.LineSpeedTester
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class DetailViewModel(
    private val repository: LocalRepository,
    private val videoId: Long,
    private val speedTester: LineSpeedTester = LineSpeedTester(),
    private val noticed: AppNoticer
) : ViewModel() {

    private val _uiState: MutableStateFlow<DetailUiState> = MutableStateFlow(DetailUiState(isLoading = true))
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private var lastRenderedEpisode: Int? = null
    private var rankedKeys = emptyList<String>()
    private var pendingReady: ((PlayTarget) -> Unit)? = null

    init {
        loadDetail()
    }

    fun loadDetail() {
        cancelPlay()
        rankedKeys = emptyList()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            repository.getDetail(videoId)
                .onSuccess { detail ->
                    // copy 保留当前已选线路，重试不清零；首次加载默认选上次播放过的线路
                    val remembered = detail.resumeLineKey?.let { key ->
                        detail.lines.indexOfFirst { it.lineKey == key }.takeIf { it >= 0 }
                    }
                    _uiState.update { st ->
                        st.copy(
                            isLoading = false,
                            detail = detail,
                            errorMessage = null,
                            selectedLineIndex = remembered ?: st.selectedLineIndex
                        )
                    }
                    speedTestIfNeeded(detail)
                }
                .onFailure { e ->
                    if (e is VideoGoneException) {
                        // 卡片是清退前渲染的，详情页一查就下架了：报片名 + 点亮首页提示条，UI 负责退回
                        viewModelScope.launch {
                            val title = repository.getTitle(videoId)
                            _uiState.update { it.copy(isLoading = false, videoGone = true, goneTitle = title) }
                            noticed.notifyVideoGone(title)
                        }
                    } else {
                        _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "加载失败") }
                    }
                }
        }
    }

    /**
     * 从播放器返回时补读续播点：只贴三个 resume 字段，不置 isLoading、不重拉线路。
     * 整页重载会让"开始播放"闪回、把用户已选线路和焦点一起冲掉，而这里要的只是一行进度。
     * 失败静默：进度读不到时保留上一次显示即可，不该把详情页变成错误页。
     *
     * 短时观看可能未落库。只保留真正出过画的集号，不挪用其他集的秒数。
     */
    fun refreshProgress() {
        if (_uiState.value.detail == null) return
        viewModelScope.launch {
            repository.getResumePoint(videoId).onSuccess { resume ->
                _uiState.update { st ->
                    val d = st.detail ?: return@update st
                    val picked = lastRenderedEpisode
                    val keepUserPick = picked != null && resume?.episodeIndex != picked
                    st.copy(
                        detail = d.copy(
                            resumeEpisodeIndex = if (keepUserPick) picked else resume?.episodeIndex,
                            resumePositionSec = if (keepUserPick) null else resume?.positionSec,
                            resumeLineKey = if (keepUserPick) null else resume?.lineKey
                        )
                    )
                }
            }
        }
    }

    /**
     * 进详情页时实测这部剧的候选线路，最快的一条写高 weight 并占住默认选中（用户口径）。
     *
     * 测速未完时这一页开着「门」：按钮照点，点了排在门后面，测完才进播放器（需求#3）。
     * 用户 2026-11-01 撤销了 10-11 那条「上次真播过的那条永久优先」——记忆线路只决定
     * 测速完成前那一瞬的默认位，赢家出来后照样把它顶掉。
     *
     * 全程后台、失败静默：测速是锦上添花，绝不能把详情页变成错误页。线路只有一条时没得比，直接跳过。
     */
    private fun speedTestIfNeeded(detail: VideoDetailDto) {
        if (detail.lines.size < 2) return
        _uiState.update { it.copy(waitingForSpeedTest = true) }
        viewModelScope.launch {
            try {
                // 节流判据要读 prefs（磁盘活），放进协程里再判，别卡在详情页渲染那一帧上
                if (!repository.shouldSpeedTest(videoId)) return@launch
                val candidates = repository.getLineCandidates(videoId).getOrNull().orEmpty()
                if (candidates.size < 2) return@launch
                val samples = withTimeoutOrNull(SPEED_TEST_TOTAL_MS) { speedTester.measure(candidates) }
                    ?: return@launch
                val ranked = LineSpeed.rank(samples)
                rankedKeys = ranked.filter { it.bytes > 0 }.map { it.lineKey }
                repository.applySpeedResult(videoId, LineSpeed.weights(ranked), System.currentTimeMillis())
                Log.d(LineSpeed.TAG, "《${detail.title}》测速完成：" +
                    ranked.joinToString { "${it.lineKey}=${it.bytesPerSec / 1024}KB/s" })
                val winner = ranked.firstOrNull { it.bytes > 0 } ?: return@launch
                val index = _uiState.value.detail?.lines?.indexOfFirst { it.lineKey == winner.lineKey } ?: -1
                if (index >= 0) _uiState.update { it.copy(selectedLineIndex = index) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LineSpeed.TAG, "测速未完成，将使用可播放线路", e)
            } finally {
                _uiState.update { it.copy(waitingForSpeedTest = false) }
                if (isActive) dispatchPlay() else cancelPlay()
            }
        }
    }

    /** 集号在点击时确定。等待中改选会替换旧请求，回调最多消费一次。 */
    fun requestPlay(episodeIndex: Int? = null, onReady: (PlayTarget) -> Unit) {
        val index = episodeIndex ?: defaultEpisode() ?: return
        pendingReady = onReady
        _uiState.update { it.copy(pendingEpisodeIndex = index, unavailableEpisodeIndex = null) }
        if (!_uiState.value.waitingForSpeedTest) dispatchPlay()
    }

    fun cancelPlay() {
        pendingReady = null
        _uiState.update { it.copy(pendingEpisodeIndex = null) }
    }

    private fun dispatchPlay() {
        val ready = pendingReady ?: return
        val index = _uiState.value.pendingEpisodeIndex ?: return
        pendingReady = null
        val target = playTarget(index)
        _uiState.update { it.copy(pendingEpisodeIndex = null, unavailableEpisodeIndex = if (target == null) index else null) }
        if (target != null) ready(target)
    }

    private fun defaultEpisode(): Int? {
        val st = _uiState.value
        val detail = st.detail ?: return null
        val episodes = detail.playableEpisodes(st.selectedLineIndex)
        return detail.resumeEpisodeIndex?.takeIf { index -> episodes.any { it.episodeIndex == index } }
            ?: episodes.firstOrNull()?.episodeIndex
    }

    /** 优先采用有测速结果且能播本集的线路，超时或无样本时保留可用的默认线路。 */
    fun playTarget(episodeIndex: Int? = null): PlayTarget? {
        val st = _uiState.value
        val d = st.detail ?: return null
        val index = episodeIndex ?: defaultEpisode() ?: return null
        val eligible = d.lines.filter { line -> line.episodes.any { it.episodeIndex == index } }
        val line = rankedKeys.firstNotNullOfOrNull { key -> eligible.firstOrNull { it.lineKey == key } }
            ?: d.lines.getOrNull(st.selectedLineIndex)?.takeIf { it in eligible }
            ?: eligible.firstOrNull() ?: return null
        return PlayTarget(
            index,
            if (index == d.resumeEpisodeIndex) d.resumePositionSec?.coerceAtLeast(0) ?: 0 else 0,
            line.lineKey
        )
    }

    /** 只接收播放器实际渲染过的集号。 */
    fun onEpisodeRendered(episodeIndex: Int) {
        lastRenderedEpisode = episodeIndex
        _uiState.update { st ->
            val d = st.detail ?: return@update st
            val keepSec = if (d.resumeEpisodeIndex == episodeIndex) d.resumePositionSec else null
            st.copy(detail = d.copy(resumeEpisodeIndex = episodeIndex, resumePositionSec = keepSec,
                resumeLineKey = d.resumeLineKey.takeIf { d.resumeEpisodeIndex == episodeIndex }))
        }
    }

    companion object {
        /** 整轮测速的封顶：单条 3 秒预算 + 播放表下钻的余量，超了就这轮不写结果、下次再测 */
        private const val SPEED_TEST_TOTAL_MS = 15_000L

        fun factory(container: AppContainer, videoId: Long) = viewModelFactory {
            initializer { DetailViewModel(container.repository, videoId, noticed = container.noticed) }
        }
    }
}
