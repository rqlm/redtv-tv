package com.redtv.tv.feature.detail

import com.redtv.tv.core.data.VideoDetailDto

data class DetailUiState(
    val isLoading: Boolean = false,
    val detail: VideoDetailDto? = null,
    val selectedLineIndex: Int = 0,
    val errorMessage: String? = null
)
