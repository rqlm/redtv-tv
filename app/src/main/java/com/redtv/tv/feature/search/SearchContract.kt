package com.redtv.tv.feature.search

import com.redtv.tv.core.data.VideoBriefDto

internal const val SEARCH_ERROR_MESSAGE = "搜索失败，请重试"

enum class SearchStatus {
    Idle, Loading, Empty, Error, Results,
}

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val status: SearchStatus = SearchStatus.Idle,
    val items: List<VideoBriefDto> = emptyList(),
    val hasMore: Boolean = false,
)
