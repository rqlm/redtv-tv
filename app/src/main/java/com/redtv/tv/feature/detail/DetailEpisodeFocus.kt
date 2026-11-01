package com.redtv.tv.feature.detail

import com.redtv.tv.core.data.EpisodeDto

/**
 * 详情页选集区的纯决策（用户 2026-11-01 需求 二.2），抽出来让 JVM 单测能离线钉住：
 * ①「看到此集」标记用黄字；②从「开始播放」按【下】进选集时，焦点跟随选择落在
 * 有观看记录的那一格，没有记录或记录集号已不在当前线路里时落第一格。
 */
internal object DetailEpisodeFocus {

    /** 不透明黄；主题次色偏金黄，用户点名要黄就别拿次色糊弄 */
    fun watchedMarkArgb(): Long = 0xFFFFEB3BL

    /**
     * 「开始播放」【下】的落点在 [episodes] 里的下标。
     * 空列表返回 0（调用方那一格根本不渲染，返回值只为不崩），越界一律回 0。
     */
    fun downTargetIndex(episodes: List<EpisodeDto>, currentEpisode: Int?): Int {
        if (episodes.isEmpty()) return 0
        val idx = episodes.indexOfFirst { it.episodeIndex == currentEpisode }
        return if (idx >= 0) idx else 0
    }
}
