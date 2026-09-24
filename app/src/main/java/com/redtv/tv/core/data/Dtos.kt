package com.redtv.tv.core.data

import com.google.gson.annotations.SerializedName

/**
 * UI 层通用的数据传输对象（原 ApiDtos，现用于 Room ↔ UI 映射）
 */

data class VideoBriefDto(
    @SerializedName("id") val id: Long = 0,
    @SerializedName("title") val title: String = "",
    @SerializedName("year") val year: String? = null,
    @SerializedName("category") val category: String? = null,
    @SerializedName("coverUrl") val coverUrl: String? = null,
    @SerializedName("episodeCount") val episodeCount: Int = 0
)

data class ProgressItemDto(
    @SerializedName("videoId") val videoId: Long = 0,
    @SerializedName("title") val title: String = "",
    @SerializedName("coverUrl") val coverUrl: String? = null,
    @SerializedName("category") val category: String? = null,
    @SerializedName("episodeIndex") val episodeIndex: Int = 0,
    @SerializedName("positionSec") val positionSec: Int = 0,
    @SerializedName("durationSec") val durationSec: Int = 0
)

data class HomeDto(
    @SerializedName("featured") val featured: List<VideoBriefDto> = emptyList(),
    @SerializedName("latest") val latest: List<VideoBriefDto> = emptyList(),
    @SerializedName("continueWatch") val continueWatch: List<ProgressItemDto> = emptyList()
)

data class CatalogDto(
    @SerializedName("total") val total: Int = 0,
    @SerializedName("categories") val categories: List<String> = emptyList(),
    @SerializedName("videos") val videos: List<VideoBriefDto> = emptyList()
)

data class EpisodeDto(
    @SerializedName("episodeIndex") val episodeIndex: Int = 0,
    @SerializedName("episodeName") val episodeName: String? = null
)

data class LineDto(
    @SerializedName("lineKey") val lineKey: String = "",
    @SerializedName("lineName") val lineName: String = "",
    @SerializedName("weight") val weight: Int = 0,
    @SerializedName("episodes") val episodes: List<EpisodeDto> = emptyList()
)

data class VideoDetailDto(
    @SerializedName("id") val id: Long = 0,
    @SerializedName("title") val title: String = "",
    @SerializedName("year") val year: String? = null,
    @SerializedName("category") val category: String? = null,
    @SerializedName("area") val area: String? = null,
    @SerializedName("coverUrl") val coverUrl: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("lines") val lines: List<LineDto> = emptyList(),
    @SerializedName("resumeEpisodeIndex") val resumeEpisodeIndex: Int? = null,
    @SerializedName("resumePositionSec") val resumePositionSec: Int? = null,
    @SerializedName("resumeLineKey") val resumeLineKey: String? = null
)
