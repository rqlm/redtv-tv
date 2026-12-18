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
import kotlinx.coroutines.CompletableDeferred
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

    /** 用户在本页点过哪一集（需求⑤）；null = 这一页还没点过 */
    private var lastClickedEpisode: Int? = null

    /** 本轮测速的门：非 null = 还在测，点播放先排队；测完（含放弃、超时）即置回 null */
    private var speedTestGate: CompletableDeferred<Unit>? = null

    /** 已经有一次点击排在门后面了：手抖连按不许在测完后连开三次播放器 */
    private var playQueued = false

    init {
        loadDetail()
    }

    fun loadDetail() {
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
     * 库里那条与用户刚点的那一集不是同一集时，**以用户的点为准**（需求⑤）：播放器看不满
     * 30 秒就不落库，回来的标记若跟着库走就会跳回上一集，等于把用户刚选的那一格弄丢了。
     * 此时秒数取空——库里那个秒数是上一集的，挪不到这一集上。
     */
    fun refreshProgress() {
        if (_uiState.value.detail == null) return
        viewModelScope.launch {
            repository.getResumePoint(videoId).onSuccess { resume ->
                _uiState.update { st ->
                    val d = st.detail ?: return@update st
                    val picked = lastClickedEpisode
                    val keepUserPick = picked != null && resume?.episodeIndex != picked
                    st.copy(
                        detail = d.copy(
                            resumeEpisodeIndex = if (keepUserPick) picked else resume?.episodeIndex,
                            resumePositionSec = if (keepUserPick) null else resume?.positionSec,
                            resumeLineKey = resume?.lineKey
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
        // 门在起协程之前建：用户可能在这轮测速跑到任何一处之前就把按钮按下去
        val gate = CompletableDeferred<Unit>()
        speedTestGate = gate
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
                repository.applySpeedResult(videoId, LineSpeed.weights(ranked), System.currentTimeMillis())
                Log.d(LineSpeed.TAG, "《${detail.title}》测速完成：" +
                    ranked.joinToString { "${it.lineKey}=${it.bytesPerSec / 1024}KB/s" })
                val winner = ranked.firstOrNull { it.bytes > 0 } ?: return@launch
                val index = _uiState.value.detail?.lines?.indexOfFirst { it.lineKey == winner.lineKey } ?: -1
                if (index >= 0) _uiState.update { it.copy(selectedLineIndex = index) }
            } finally {
                // 放弃、超时、异常都得开门：门开着不放，按钮就成了死的
                speedTestGate = null
                _uiState.update { it.copy(waitingForSpeedTest = false) }
                gate.complete(Unit)
            }
        }
    }

    /**
     * 点播放（大按钮或选集格子）：测速还在跑就排在门后面，测完才进播放器（需求#3）。
     *
     * 目标在**放行的那一刻**现取，不拿点击时的快照——那一瞬之后选中位可能被测速赢家挪走，
     * 快照带的是刚被判定更慢的那条。等待期间重复点击只认第一下。
     */
    fun requestPlay(episodeIndex: Int? = null, onReady: (PlayTarget) -> Unit) {
        val gate = speedTestGate
        if (gate == null) {
            playTarget(episodeIndex)?.let(onReady)
            return
        }
        if (playQueued) return
        playQueued = true
        viewModelScope.launch {
            gate.await()
            playQueued = false
            playTarget(episodeIndex)?.let(onReady)
        }
    }

    /**
     * 进播放器那一刻的三件套：集数取用户点的那一格（不点就是续播那集或首集），
     * 秒数只在"就是续播那一集"时带上，线路取当下选中那条。
     */
    fun playTarget(episodeIndex: Int? = null): PlayTarget? {
        val st = _uiState.value
        val d = st.detail ?: return null
        val line = d.lines.getOrNull(st.selectedLineIndex) ?: return null
        if (line.episodes.isEmpty()) return null
        if (episodeIndex != null && line.episodes.none { it.episodeIndex == episodeIndex }) return null
        val resumeEp = d.resumeEpisodeIndex?.takeIf { target ->
            line.episodes.any { it.episodeIndex == target }
        }
        val index = episodeIndex ?: resumeEp ?: line.episodes.first().episodeIndex
        return PlayTarget(
            index,
            if (index == resumeEp) d.resumePositionSec?.coerceAtLeast(0) ?: 0 else 0,
            line.lineKey
        )
    }

    /**
     * 用户在选集区点了哪一集（需求⑤）：标记当场跟到那一格，不等播放器落库、也不等返回时的进度补读。
     *
     * 秒数只在"点回原来那一集"时保留——那一格上的秒数是那一集看过的位置；换集就是从片头开始，
     * 把上一集的秒数挪过来等于让用户第 4 集一上来就跳到半小时。
     */
    fun onEpisodeClicked(episodeIndex: Int) {
        lastClickedEpisode = episodeIndex
        _uiState.update { st ->
            val d = st.detail ?: return@update st
            val keepSec = if (d.resumeEpisodeIndex == episodeIndex) d.resumePositionSec else null
            st.copy(detail = d.copy(resumeEpisodeIndex = episodeIndex, resumePositionSec = keepSec))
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
