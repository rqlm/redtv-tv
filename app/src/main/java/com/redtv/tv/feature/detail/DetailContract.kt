package com.redtv.tv.feature.detail

import com.redtv.tv.core.data.VideoDetailDto

data class DetailUiState(
    val isLoading: Boolean = false,
    val detail: VideoDetailDto? = null,
    val selectedLineIndex: Int = 0,
    val errorMessage: String? = null,
    /** 条目已被清退：墓碑是永久的，"重新加载"是死路，UI 据此退回首页而不是摆按钮 */
    val videoGone: Boolean = false,
    val goneTitle: String? = null
)
