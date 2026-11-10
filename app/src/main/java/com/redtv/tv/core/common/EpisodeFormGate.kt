package com.redtv.tv.core.common

/** 单集豁免线：2026 及以后的新片源站常只先放出一集，那是还没更完，不是电影 */
const val SINGLE_EPISODE_EXEMPT_YEAR = 2026

/**
 * 单集形态闸门（用户裁决"我要的是电视剧，只有一集的肯定不是，2026 年及以后除外"）：
 * 上一道闸门只在"同名剧集已在库"时才拦，库里没有同名剧集的电影版照样进得来（《地道战》《羊城暗哨》
 * 这批 56 部就是这么攒下的）。这里不看同名，只看形态本身：只有一集、年份又不到 2026 的，一律拒收。
 * 无年份按 0 计，一样拦——片库里认不出年份的单集只会是源站拼出来的短片。
 */
fun rejectsSingleEpisode(year: String?, episodeCount: Int, cutoffYear: Int = SINGLE_EPISODE_EXEMPT_YEAR): Boolean {
    if (episodeCount != 1) return false
    return (year?.toIntOrNull() ?: 0) < cutoffYear
}
