package com.redtv.tv.core.spider

import android.content.Context
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * CMS 数据采集服务：从配置的订阅源拉取视频并清洗入库
 */
class CollectorService(private val context: Context) {
    private val db by lazy { AppDatabase.getDatabase(context) }
    private val fetcher = CmsFetcher()

    /**
     * 全量采集所有启用的 CMS 源；进程级互斥，重复触发直接返回，防止首启重试与定时任务并发双写
     */
    suspend fun collectAll(): CollectResult = withContext(Dispatchers.IO) {
        if (!SpiderWriteGate.tryEnter()) {
            android.util.Log.d("CollectorService", "已有采集/回填任务进行中，跳过重复触发")
            return@withContext CollectResult(error = ERR_IN_PROGRESS)
        }
        try {
            collectAllOnce()
        } finally {
            SpiderWriteGate.leave()
        }
    }

    private suspend fun collectAllOnce(): CollectResult {
        android.util.Log.i("CollectorService", "开始全量采集")
        val sites = db.sourceSiteDao().getAllActive()
        if (sites.isEmpty()) {
            android.util.Log.w("CollectorService", "无可用采集源")
            return CollectResult(error = "无可用采集源")
        }
        android.util.Log.i("CollectorService", "发现 ${sites.size} 个活跃源: ${sites.joinToString(", ") { it.name }}")

        var totalScanned = 0
        var totalNew = 0
        var totalDup = 0
        var totalLines = 0
        var totalRejected = 0

        for (site in sites) {
            try {
                android.util.Log.i("CollectorService", "正在采集: ${site.name} (${site.apiUrl})")
                val result = collectFromSite(site)
                android.util.Log.i("CollectorService", "${site.name} 完成: 扫描${result.scanned}, 新增${result.newVideos}, 重复${result.duplicates}, 线路${result.newLines}, 拒绝${result.rejected}")
                totalScanned += result.scanned
                totalNew += result.newVideos
                totalDup += result.duplicates
                totalLines += result.newLines
                totalRejected += result.rejected
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 让路等待中被 WorkManager 取消：整轮中止，剩余源下轮再采（已入库部分保留）
            } catch (e: Exception) {
                android.util.Log.e("CollectorService", "${site.name} 采集失败: ${e.message}", e)
            }
        }

        android.util.Log.i("CollectorService", "全量采集完成: 总计扫描${totalScanned}, 新增${totalNew}, 重复${totalDup}, 线路${totalLines}, 拒绝${totalRejected}")

        return CollectResult(
            scanned = totalScanned,
            newVideos = totalNew,
            duplicates = totalDup,
            newLines = totalLines,
            rejected = totalRejected
        )
    }

    companion object {
        const val ERR_IN_PROGRESS = "采集进行中"
    }

    private suspend fun collectFromSite(site: SourceSiteEntity): CollectResult {
        var scanned = 0
        var newVideos = 0
        var duplicates = 0
        var newLines = 0
        var rejected = 0

        // 先获取分类表，确定红色分类的 typeId
        android.util.Log.d("CollectorService", "获取 ${site.name} 分类列表...")
        val types = fetcher.categories(site.apiUrl)
        android.util.Log.d("CollectorService", "${site.name} 返回 ${types.size} 个分类")

        val redTypeIds = types.filter { type ->
            VideoNormalizer.classify(type.name, "", "") != null
        }.map { it.id }
        android.util.Log.d("CollectorService", "${site.name} 匹配到 ${redTypeIds.size} 个红色分类: $redTypeIds")

        // 如果没有明确的红色分类，则遍历所有页
        val typeIdsToFetch = if (redTypeIds.isNotEmpty()) redTypeIds else listOf(0)

        for (typeId in typeIdsToFetch) {
            var page = 1
            var hasMore = true
            var pageCount = 0

            while (hasMore) {
                // 用户正在看片时让路：按键后 5 秒内、或正在缓冲都不推进
                PlaybackGate.awaitQuiet()
                val response = try {
                    fetcher.list(site.apiUrl, typeId, page)
                } catch (e: Exception) {
                    android.util.Log.e("CollectorService", "${site.name} typeId=$typeId page=$page 请求失败: ${e.message}")
                    break
                }

                if (pageCount == 0) pageCount = response.pageCount
                scanned += response.items.size
                hasMore = page < response.pageCount

                for (item in response.items) {
                    // 采样日志：每源前3个视频打印 playUrl 状态
                    if (scanned <= 3) {
                        android.util.Log.d("CollectorService", "样本视频: ${item.name} | playFrom=${item.playFrom.take(50)} | playUrl=${item.playUrl.take(80)}")
                    }

                    val category = VideoNormalizer.classify(
                        title = item.name,
                        typeName = item.typeName,
                        area = item.area,
                        desc = item.desc
                    )

                    if (category == null) {
                        rejected++
                        continue
                    }

                    val dedupKey = VideoNormalizer.dedupKey(item.name, item.year)
                    val episodeCount = maxEpisodeCount(item)
                    val existing = db.videoDao().findByDedupKey(dedupKey)
                        ?: db.videoDao().findDuplicate(item.name, VideoNormalizer.cleanYear(item.year), item.desc)

                    if (existing != null) {
                        // 人工清退过的剧留了墓碑行：命中即永久拒绝，不再补线路、不再复活
                        if (existing.deleted == 1) {
                            android.util.Log.d("CollectorService", "视频 ${item.name} 已被清退，拒绝入库")
                            rejected++
                            continue
                        }
                        duplicates++
                        // 补充新线路
                        val linesAdded = insertPlayLines(existing.id, site.id, item)
                        newLines += linesAdded
                    } else if (db.videoDao().rejectsMovieForm(item.name, episodeCount)) {
                        android.util.Log.d("CollectorService", "《${item.name}》剧集形态已在库，拒收电影形态")
                        rejected++
                    } else if (rejectsSingleEpisode(VideoNormalizer.cleanYear(item.year), episodeCount)) {
                        android.util.Log.i("CollectorService", "《${item.name}》(${item.year.ifBlank { "-" }}) 只有一集，不是电视剧，拒收")
                        rejected++
                    } else if (SynopsisGate.rejectsBlankSynopsis(item.desc)) {
                        android.util.Log.i("CollectorService", "《${item.name}》(${item.year.ifBlank { "-" }}) 简介为空，拒收")
                        rejected++
                    } else if (SynopsisGate.rejects(context, item.name, item.desc)) {
                        android.util.Log.i("CollectorService", "《${item.name}》简介与片单同名条目零重合，判同名异物拒收")
                        rejected++
                    } else {
                        // 插入新视频
                        val videoId = db.videoDao().insert(
                            VideoEntity(
                                title = item.name,
                                year = VideoNormalizer.cleanYear(item.year),
                                area = item.area.takeIf { it.isNotBlank() },
                                category = category,
                                coverUrl = item.pic.takeIf { it.isNotBlank() },
                                description = item.desc,
                                dedupKey = dedupKey,
                                remoteVodId = item.vodId,
                                sourceSiteId = site.id,
                                typeName = item.categoryName,
                                redTheme = 1,
                                status = 1
                            )
                        )

                        if (videoId > 0) {
                            newVideos++
                            val linesAdded = insertPlayLines(videoId, site.id, item)
                            newLines += linesAdded
                        }
                    }
                }

                page++
                // 分页限流：看片期间每页都歇 1.5s 给播放让路，空闲时维持每 10 页 500ms
                if (PlaybackGate.watching) delay(1_500) else if (page % 10 == 0) delay(500)
                if (page > 50) break // 防止无限循环
            }
        }

        return CollectResult(
            scanned = scanned,
            newVideos = newVideos,
            duplicates = duplicates,
            newLines = newLines,
            rejected = rejected
        )
    }

    internal suspend fun insertPlayLines(videoId: Long, siteId: Long, item: CmsVideoItem): Int {
        if (item.playUrl.isBlank()) {
            android.util.Log.d("CollectorService", "视频 ${item.name} playUrl 为空，跳过线路插入")
            return 0
        }

        // 多线路必须先按块切：macCMS vod_play_url 各线路集表以 "$$$" 相连（实测
        // 第40集$url$$$第1集$url），与 vod_play_from 的线路名一一对应。
        // 摊平成一条列表再均分，会把后续线路的首集吞进上一线路末段的 URL，
        // 表现为"很多影视没有第1集"，且吞并出来的那条 URL 是死链。
        val lineBlobs = splitPlayUrlBlocks(item.playUrl)
        if (lineBlobs.isEmpty()) return 0

        // 块内解析：CMS 有两种格式
        // A. 标准：集名1$url1#集名2$url2#... （# 分隔集，$ 分隔名和URL）
        // B. 混排：集名1$url1$集名2$url2$... （无 #，全部用 $ 分隔，两两配对）
        // 线路名分隔符各家不统一（实测有 "$$" 也有 "$$$"），按单 "$" 切再丢弃空串可同时兼容
        val fromList = item.playFrom.split("$").filter { it.isNotBlank() }
        val lines = lineBlobs.mapIndexed { i, blob ->
            Pair(fromList.getOrNull(i) ?: "线路${i + 1}", parseEpisodes(blob))
        }.filter { it.second.isNotEmpty() }
        if (lines.isEmpty()) return 0

        // 形态守卫：目标条目已是多集剧集时，单集（电影形态）线路不得混入——与合并迁移"电影线路不搬进剧集"同一口径
        // 集数按 EpisodeNaming 的跨度口径读，火狐那种一行装 20 集的打包块不会被当成"只有一集"
        if (lines.maxOf { EpisodeNaming.blockEpisodeCount(it.second.map { ep -> ep.name }) } <= 1 &&
            db.playLineDao().maxActiveEpisodeIndex(videoId) > 1
        ) {
            android.util.Log.d("CollectorService", "视频 $videoId 是剧集形态，拒收单集线路")
            return 0
        }

        var count = 0
        // 检查-写入必须同事务：tb_play_line 无唯一索引兜底，"先查已存集序号再逐条插"若被另一条链插进中间，
        // 同一集就会落两行，集数口径（MAX(episode_index)）随之失真
        db.withTransaction {
            for ((lineName, lineEpisodes) in lines) {
                // 幂等守卫：同一视频+源+线路已入库的集序号跳过，防止重复采集全量翻倍
                val existingIndexes = db.playLineDao()
                    .getExistingEpisodeIndexes(videoId, siteId, lineName.trim())
                    .toHashSet()
                val names = lineEpisodes.map { it.name }
                for ((index, ep) in lineEpisodes.withIndex()) {
                    if (ep.url.isBlank()) continue
                    val ordinal = EpisodeNaming.episodeIndexOf(names, index)
                    if (ordinal in existingIndexes) continue

                    val inserted = db.playLineDao().insert(
                        PlayLineEntity(
                            videoId = videoId,
                            sourceSiteId = siteId,
                            lineName = lineName.trim(),
                            episodeIndex = ordinal,
                            episodeName = ep.name.ifBlank { "第${ordinal}集" },
                            playUrl = ep.url,
                            weight = 0
                        )
                    )
                    if (inserted > 0) count++
                }
            }
        }
        android.util.Log.d("CollectorService", "视频 ${item.name} 插入 $count 条线路 (${lines.size} 个线路)")
        return count
    }

    /** 形态判定用：该条目最长的一条线路有几集（<=1 即电影形态）。
     *  火狐系整块打包线按集名跨度读，"第1-20集…第61-80集完结"是 80 集不是 4 行 */
    internal fun maxEpisodeCount(item: CmsVideoItem): Int =
        splitPlayUrlBlocks(item.playUrl).maxOfOrNull {
            EpisodeNaming.blockEpisodeCount(parseEpisodes(it).map { ep -> ep.name })
        } ?: 0

    /** 单集数据 */
    private data class EpisodeEntry(val name: String, val url: String)

    /**
     * 拆出每条线路自己的播放地址块：macCMS 多线路以 "$$$" 分隔，与 vod_play_from 的线路名顺序一一对应。
     */
    private fun splitPlayUrlBlocks(playUrl: String): List<String> =
        playUrl.split("$$$").filter { it.isNotBlank() }

    /**
     * 解析单条线路的播放地址为 (集名, URL) 对列表
     * 支持两种 CMS 格式：
     * - 标准格式：集名1$url1#集名2$url2#...（含 # 分隔即按段解析）
     * - 混排格式：集名1$url1$集名2$url2$...（无 # 时按 名$URL 交替扫描配对）
     */
    private fun parseEpisodes(playUrl: String): List<EpisodeEntry> {
        val entries = mutableListOf<EpisodeEntry>()

        if (playUrl.contains('#')) {
            // 标准格式：按 # 分割后，每段是 "集名$url"
            for (seg in playUrl.split("#").filter { it.isNotBlank() }) {
                val parts = seg.split("$", limit = 2)
                if (parts.size == 2 && parts[1].isNotBlank()) {
                    entries.add(EpisodeEntry(parts[0].trim(), parts[1].trim()))
                } else if (parts.size == 1 && parts[0].isNotBlank()) {
                    // 只有 URL 没有集名
                    entries.add(EpisodeEntry("", parts[0].trim()))
                }
            }
            return entries
        }

        // 混排格式：段以 "$" 分隔且名/URL 交替；URL 截断到下一个 '$'，避免越界吞并后续集名
        if (!playUrl.contains('$')) {
            // 无任何 $：整串就是一条裸 URL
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
}

data class CollectResult(
    val scanned: Int = 0,
    val newVideos: Int = 0,
    val duplicates: Int = 0,
    val newLines: Int = 0,
    val rejected: Int = 0,
    val error: String? = null
)
