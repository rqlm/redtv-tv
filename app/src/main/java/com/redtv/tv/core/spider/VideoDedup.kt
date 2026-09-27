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
    val prefix = buildString {
        for (ch in norm) {
            if (ch == '%' || ch == '_' || ch == '\\') append('\\')
            append(ch)
        }
        append("|%")
    }
    return findDedupCandidates(prefix, desc.orEmpty()).firstOrNull {
        VideoNormalizer.isSameVideo(title, year, desc, it.title, it.year, it.description)
    }
}
