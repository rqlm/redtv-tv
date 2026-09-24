package com.redtv.tv.feature.browse

import com.redtv.tv.core.data.VideoBriefDto

data class BrowseUiState(
    val isLoading: Boolean = false,
    val total: Int = 0,
    val categories: List<String> = emptyList(),
    val videos: List<VideoBriefDto> = emptyList(),
    val selectedCategory: String? = null,
    val errorMessage: String? = null
)
