package com.redtv.tv.core.spider

import com.redtv.tv.core.common.EpisodeNaming

/**
 * 播放串解析（2026-12-18 P3 拆分自 [CollectorService] 的私有函数，行为逐字不变）。
 *
 * CMS 的 `vod_play_url` 有两种常见形态，外加火狐系整块打包线：
 * - `$` 分隔的「集名$地址$集名$地址…」；
 * - `#` 分隔的「集名$地址#集名$地址…」；
 * - 整块打包线「第1-20集$地址#第21-40集$地址…」，集名跨度由 [EpisodeNaming.blockEpisodeCount] 读。
 *
 * 抽成无状态 object 的目的：解析是采集入库最易出错的纯逻辑，独立后可被单测直接钉住，
 * 不必经过 [CollectorService] 的数据库/网络/协程夹具。
 */
internal object PlayUrlParser {

    /** 一条解析出来的剧集：集名（可空串）与播放地址 */
    data class EpisodeEntry(val name: String, val url: String)

    /** 多线路打包串：`$$$` 分隔各条线路 */
    fun splitPlayUrlBlocks(playUrl: String): List<String> =
        playUrl.split("$$$").filter { it.isNotBlank() }

    /**
     * 单条线路的播放串 → 剧集列表。空/无法解析的段不产出条目。
     * 语义与拆分前 [CollectorService] 私有实现逐字一致（含 `$` 两两成对与 `#` 优先分支）。
     */
    fun parseEpisodes(playUrl: String): List<EpisodeEntry> {
        val entries = mutableListOf<EpisodeEntry>()

        if (playUrl.contains('#')) {
            for (seg in playUrl.split("#").filter { it.isNotBlank() }) {
                val parts = seg.split("$", limit = 2)
                if (parts.size == 2 && parts[1].isNotBlank()) {
                    entries.add(EpisodeEntry(parts[0].trim(), parts[1].trim()))
                } else if (parts.size == 1 && parts[0].isNotBlank()) {
                    entries.add(EpisodeEntry("", parts[0].trim()))
                }
            }
            return entries
        }

        if (!playUrl.contains('$')) {
            val url = playUrl.trim()
            if (url.isNotEmpty()) entries.add(EpisodeEntry("", url))
            return entries
        }
        var i = 0
        while (i < playUrl.length) {
            val nameEnd = playUrl.indexOf('$', i)
            if (nameEnd < 0) break
            val name = playUrl.substring(i, nameEnd).trim()
            val urlStart = nameEnd + 1
            val nextDollar = playUrl.indexOf('$', urlStart)
            val url = if (nextDollar < 0) playUrl.substring(urlStart).trim()
            else playUrl.substring(urlStart, nextDollar).trim()
            if (url.isNotBlank()) entries.add(EpisodeEntry(name, url))
            if (nextDollar < 0) break
            i = nextDollar + 1
        }
        return entries
    }

    /**
     * 新建前必须至少有一条能解析出地址的线路。
     * 空白/不可解析的播放串算出 0 集，而形态闸门只拦"恰好 1 集"，0 集会直接穿到 insert，
     * 在片库里留下一张点开就报错的空壳封面。只看新建分支：已有条目的补线路路径不受影响。
     */
    fun hasPlayableLine(item: CmsVideoItem): Boolean =
        splitPlayUrlBlocks(item.playUrl).any { parseEpisodes(it).isNotEmpty() }

    /**
     * 形态判定用：该条目最长的一条线路有几集（<=1 即电影形态）。
     * 火狐系整块打包线按集名跨度读，"第1-20集…第61-80集完结"是 80 集不是 4 行。
     */
    fun maxEpisodeCount(item: CmsVideoItem): Int =
        splitPlayUrlBlocks(item.playUrl).maxOfOrNull {
            EpisodeNaming.blockEpisodeCount(parseEpisodes(it).map { ep -> ep.name })
        } ?: 0
}
