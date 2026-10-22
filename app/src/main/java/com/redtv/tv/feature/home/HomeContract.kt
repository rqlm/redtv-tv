package com.redtv.tv.feature.home

import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto

data class HomeUiState(
    val isLoading: Boolean = false,
    val isInitializing: Boolean = false, // 首次启动数据库初始化中
    val isOnline: Boolean = true, // 断网时首页顶部提示横幅
    val featured: List<VideoBriefDto> = emptyList(),
    val latest: List<VideoBriefDto> = emptyList(),
    val catalogIds: List<Long> = emptyList(), // 全部影视的目录（只有 id，卡面按窗口回表取）
    val continueWatch: List<ProgressItemDto> = emptyList(),
    val errorMessage: String? = null,
    val notice: String? = null, // 一次性提示条（如"《XX》已下架"），UI 展示后由 clearNotice 消费
    val libraryRecovery: String? = null // 片库损坏重建后待用户处置的横幅文案：常驻，处置完才消失
)
