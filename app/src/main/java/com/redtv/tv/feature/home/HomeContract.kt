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

/**
 * 加载/初始化/错误三态：变化频率最高、且与内容数据无耦合，单独一条流。
 * 拆出来的理由是 uiState 每次任一字段变化都全量 copy 并触发重组；
 * 把 isLoading/isInitializing/errorMessage 独立后，内容刷新不再带动整棵首页树重组。
 */
data class HomeLoadingState(
    val isLoading: Boolean = false,
    val isInitializing: Boolean = false,
    val errorMessage: String? = null
)

/** 内容数据：featured（轮播）、latest（最新入库）、catalogIds（全部影视目录） */
data class HomeContentState(
    val featured: List<VideoBriefDto> = emptyList(),
    val latest: List<VideoBriefDto> = emptyList(),
    val catalogIds: List<Long> = emptyList()
)

/** 一次性提示与常驻片库重建横幅 */
data class HomeNoticeState(
    val notice: String? = null,
    val libraryRecovery: String? = null
)
