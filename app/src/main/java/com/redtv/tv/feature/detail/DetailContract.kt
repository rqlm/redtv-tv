package com.redtv.tv.feature.detail

import com.redtv.tv.core.data.VideoDetailDto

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
    val waitingForSpeedTest: Boolean = false
)

/**
 * 进播放器那一刻要用的三件套：哪一集、从第几秒、走哪条线。
 *
 * 由 ViewModel 在放行的那一刻现取，不用点击时的快照——测速完会把选中位挪到最快那条，
 * 快照里带的还是测速前那条，等于用户按「开始播放」播了一条刚被判定更慢的线路（需求#3）。
 */
data class PlayTarget(
    val episodeIndex: Int,
    val resumeSec: Int,
    val lineKey: String?
)
