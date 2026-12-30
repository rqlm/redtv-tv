package com.redtv.tv.feature.detail

import com.redtv.tv.core.data.VideoDetailDto
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.player.playableEpisodes

data class DetailUiState(
    val isLoading: Boolean = false,
    val detail: VideoDetailDto? = null,
    val selectedLineIndex: Int = 0,
    val errorMessage: String? = null,
    /** 条目已被清退：墓碑是永久的，"重新加载"是死路，UI 据此退回首页而不是摆按钮 */
    val videoGone: Boolean = false,
    val goneTitle: String? = null,
    /**
     * 这一轮线路测速还在跑：按钮照点，点了排在门后面，测完才进播放器（需求#3）。
     * 只有一条线路时压根不测速，这一格永远是 false。
     */
    val waitingForSpeedTest: Boolean = false,
    val pendingEpisodeIndex: Int? = null,
    val unavailableEpisodeIndex: Int? = null
)

/** 同一集优先显示选中线路的名称，短线路不应使其他线路的集数从选集区消失。 */
internal fun VideoDetailDto.playableEpisodes(selected: Int): List<EpisodeDto> =
    lines.playableEpisodes(selected)

/**
 * 进播放器那一刻要用的三件套：哪一集、从第几秒、走哪条线。
 *
 * 点击时确定集数，测速结束后再从能播这一集的线路中选择。
 */
data class PlayTarget(
    val episodeIndex: Int,
    val resumeSec: Int,
    val lineKey: String?
)
