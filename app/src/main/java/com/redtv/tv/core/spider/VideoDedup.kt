package com.redtv.tv.core.spider

import com.redtv.tv.core.data.local.VideoDao
import com.redtv.tv.core.data.local.VideoEntity

/**
 * 三项两同查重：SQL 只捞"归一剧名相同"或"简介逐字相同"的候选，
 * 是否算同一部交给 [VideoNormalizer.isSameVideo] 复核，避免把 LIKE 当判定。
 */
suspend fun VideoDao.findDuplicate(title: String, year: String?, desc: String?): VideoEntity? {
    val norm = VideoNormalizer.normTitle(title)
    if (norm.isEmpty() && desc.isNullOrBlank()) return null
    return findDedupCandidates(likePrefix(norm), desc.orEmpty()).firstOrNull {
        VideoNormalizer.isSameVideo(title, year, desc, it.title, it.year, it.description)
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

/** dedup_key 的归一剧名前缀（LIKE 转义），形如 `剧名|%` */
private fun likePrefix(norm: String): String = buildString {
    for (ch in norm) {
        if (ch == '%' || ch == '_' || ch == '\\') append('\\')
        append(ch)
    }
    append("|%")
}
