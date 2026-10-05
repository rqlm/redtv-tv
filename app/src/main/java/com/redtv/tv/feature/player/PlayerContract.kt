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
    val notice: String? = null,
    /** 条目在播放前已被清退：线路列表注定为空，逐条重试是死路，UI 据此退回首页 */
    val videoGone: Boolean = false,
    val goneTitle: String? = null
)

/**
 * 首页徽章按"全剧最全线路"计集数，播放器只能按"当前线路"计——
 * 两个数不等时把口径各自写明，否则会被读成数据错乱。
 */
fun episodeLabel(state: PlayerUiState): String {
    val current = state.episodes.size
    val total = state.lines.maxOfOrNull { it.episodes.size } ?: current
    val head = "第${state.episodeIndex}集"
    return if (total > current) "$head · 共${total}集 · 本线${current}集" else "$head · 共${current}集"
}
