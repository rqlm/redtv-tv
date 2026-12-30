package com.redtv.tv.feature.search

import com.redtv.tv.core.data.VideoBriefDto

enum class SearchStatus {
    Idle, Loading, Empty, Error, Results,
}

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val status: SearchStatus = SearchStatus.Idle,
    val items: List<VideoBriefDto> = emptyList(),
    val hasMore: Boolean = false,
) {
    private val edited: Boolean get() = submittedQuery.isNotEmpty() && query.trim() != submittedQuery
    internal val submitLabelQuery: String? get() = query.trim().takeIf { edited && it.isNotEmpty() }
    internal val retryLabelQuery: String? get() = submittedQuery.takeIf { edited }
}
