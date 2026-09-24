package com.redtv.tv.feature.player

import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto

data class PlayerUiState(
    val videoId: Long,
    val episodeIndex: Int,
    val resumeSec: Int = 0,
    val lineKey: String? = null,
    val title: String = "",
    val streamUrl: String? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val episodes: List<EpisodeDto> = emptyList(),
    val lines: List<LineDto> = emptyList(),
    /** 自动换线提示，UI 展示后由 clearNotice 消费 */
    val notice: String? = null
)
