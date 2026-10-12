package com.redtv.tv.core.spider

import com.redtv.tv.core.data.local.VideoDao
import com.redtv.tv.core.data.local.VideoEntity

/**
 * 三项两同查重（放宽版）：SQL 只捞候选（剥名模糊前缀或简介逐字相同），
 * 是否算同一部交给 [VideoNormalizer.isSameVideoLoose] 复核，避免把 LIKE 当判定。
 * 模糊前缀把"题名带后缀变体"（网络版/年份/空格）也捞进来——这正是旧版漏网的 7 条。
 */
suspend fun VideoDao.findDuplicate(
    title: String, year: String?, area: String?, category: String?, desc: String?
): VideoEntity? {
    val norm = VideoNormalizer.normTitle(title)
    if (norm.isEmpty() && desc.isNullOrBlank()) return null
    val loose = VideoNormalizer.looseTitle(title, year)
    val titlePrefix = if (loose.isNotEmpty()) looseLikePrefix(loose) else likePrefix(norm)
    return findDedupCandidates(titlePrefix, desc.orEmpty()).firstOrNull {
        VideoNormalizer.isSameVideoLoose(
            title, year, area, category, desc,
            it.title, it.year, it.area, it.category, it.description
        )
    }
}

/**
 * 形态闸门（用户裁决"电视剧形态为先"）：同名活条目里已有剧集形态时，电影形态（单集）的新条目一律拒收。
 * 三项两同挡不住"同名 + 不同年份 + 不同简介"的电影版，这里补上。只拦新增，存量同名并存的条目不动。
 */
suspend fun VideoDao.rejectsMovieForm(title: String, episodeCount: Int): Boolean {
    if (episodeCount > 1) return false
    val norm = VideoNormalizer.normTitle(title)
    if (norm.isEmpty()) return false
    return countActiveSeriesWithTitle(likePrefix(norm)) > 0
}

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

/** dedup_key 的归一剧名前缀（LIKE 转义），形如 `剧名|%` */
private fun likePrefix(norm: String): String = buildString {
    for (ch in norm) {
        if (ch == '%' || ch == '_' || ch == '\\') append('\\')
        append(ch)
    }
    append("|%")
}

/** 剥名模糊前缀（LIKE 转义），形如 `剧名%|%`：% 吞掉库内行的题目后缀再接分隔符，精确名也命中；判定仍由 isSameVideoLoose 复核 */
private fun looseLikePrefix(loose: String): String = buildString {
    for (ch in loose) {
        if (ch == '%' || ch == '_' || ch == '\\') append('\\')
        append(ch)
    }
    append("%|%")
}
