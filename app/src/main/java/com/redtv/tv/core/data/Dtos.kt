package com.redtv.tv.core.data

/**
 * UI 层通用的数据传输对象（Room ↔ UI 映射）
 */

data class VideoBriefDto(
    val id: Long = 0,
    val title: String = "",
    val year: String? = null,
    val category: String? = null,
    val coverUrl: String? = null,
    val episodeCount: Int = 0
)

data class ProgressItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val coverUrl: String? = null,
    val category: String? = null,
    val episodeIndex: Int = 0,
    val positionSec: Int = 0,
    val durationSec: Int = 0
)

data class HomeDto(
    val featured: List<VideoBriefDto> = emptyList(),
    val latest: List<VideoBriefDto> = emptyList(),
    val continueWatch: List<ProgressItemDto> = emptyList()
)

data class CatalogDto(
    val total: Int = 0,
    val categories: List<String> = emptyList(),
    val videos: List<VideoBriefDto> = emptyList()
)

data class EpisodeDto(
    val episodeIndex: Int = 0,
    val episodeName: String? = null
)

data class LineDto(
    val lineKey: String = "",
    val lineName: String = "",
    val weight: Int = 0,
    val episodes: List<EpisodeDto> = emptyList()
)

data class VideoDetailDto(
    val id: Long = 0,
    val title: String = "",
    val year: String? = null,
    val category: String? = null,
    val area: String? = null,
    val coverUrl: String? = null,
    val description: String? = null,
    val lines: List<LineDto> = emptyList(),
    val resumeEpisodeIndex: Int? = null,
    val resumePositionSec: Int? = null,
    val resumeLineKey: String? = null
)
