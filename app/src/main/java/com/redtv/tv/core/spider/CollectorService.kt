package com.redtv.tv.core.spider

import android.content.Context
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoEntity
import com.redtv.tv.core.util.RedLogger
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * CMS 数据采集服务：从配置的订阅源拉取视频并清洗入库
 */
class CollectorService(private val context: Context) {
    private val db by lazy { AppDatabase.getDatabase(context) }
    private val fetcher = CmsFetcher()
    private val retryStateBySite = mutableMapOf<Long, SiteRetryState>()

    /**
     * 全量采集所有启用的 CMS 源；进程级互斥，重复触发直接返回，防止首启重试与定时任务并发双写
     */
    suspend fun collectAll(): CollectResult = withContext(Dispatchers.IO) {
        if (!SpiderWriteGate.tryEnter()) {
            RedLogger.w(TAG, "已有采集/回填任务进行中，跳过重复触发")
            return@withContext CollectResult(error = ERR_IN_PROGRESS)
        }
        try {
            collectAllOnce()
        } finally {
            SpiderWriteGate.leave()
        }
    }

    private suspend fun collectAllOnce(): CollectResult {
        RedLogger.i(TAG, "开始全量采集")
        val sites = db.sourceSiteDao().getAllActive()
        if (sites.isEmpty()) {
            RedLogger.w(TAG, "无可用采集源")
            return CollectResult(error = "无可用采集源")
        }
        RedLogger.i(TAG, "发现 ${sites.size} 个活跃源: ${sites.joinToString(", ") { it.name }}")

        var totalScanned = 0
        var totalNew = 0
        var totalDup = 0
        var totalLines = 0
        var totalRejected = 0

        val now = System.currentTimeMillis()
        for (site in sites) {
            val retryState = retryStateBySite.getOrPut(site.id) { SiteRetryState() }
            if (retryState.nextRetryAtMs > now) {
                val remainingMs = retryState.nextRetryAtMs - now
                RedLogger.i(
                    TAG,
                    "源站 ${site.name} 进入冷却，类型=${retryState.lastFailureType ?: "unknown"}, 连续失败${retryState.consecutiveFailures}次，剩余${remainingMs}ms"
                )
                continue
            }

            try {
                RedLogger.i(TAG, "正在采集: ${site.name} (${site.apiUrl})")
                val result = collectFromSite(site)
                retryState.reset()
                RedLogger.i(
                    TAG,
                    "${site.name} 完成: 扫描${result.scanned}, 新增${result.newVideos}, 重复${result.duplicates}, 线路${result.newLines}, 拒绝${result.rejected}"
                )
                totalScanned += result.scanned
                totalNew += result.newVideos
                totalDup += result.duplicates
                totalLines += result.newLines
                totalRejected += result.rejected
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                retryState.recordFailure(now, "timeout")
                RedLogger.w(TAG, "${site.name} 采集超时，进入重试冷却: ${e.message}", e)
            } catch (e: IOException) {
                retryState.recordFailure(now, "io")
                RedLogger.w(TAG, "${site.name} 采集网络异常，进入重试冷却: ${e.message}", e)
            } catch (e: Exception) {
                retryState.recordFailure(now, "exception")
                RedLogger.e(TAG, "${site.name} 采集失败，进入重试冷却: ${e.message}", e)
            }
        }

        RedLogger.i(
            TAG,
            "全量采集完成: 总计扫描${totalScanned}, 新增${totalNew}, 重复${totalDup}, 线路${totalLines}, 拒绝${totalRejected}"
        )

        return CollectResult(
            scanned = totalScanned,
            newVideos = totalNew,
            duplicates = totalDup,
            newLines = totalLines,
            rejected = totalRejected
        )
    }

    companion object {
        private const val TAG = "CollectorService"
        const val ERR_IN_PROGRESS = "采集进行中"
    }

    private suspend fun collectFromSite(site: SourceSiteEntity): CollectResult {
        var scanned = 0
        var newVideos = 0
        var duplicates = 0
        var newLines = 0
        var rejected = 0

        RedLogger.d(TAG, "获取 ${site.name} 分类列表...")
        val types = fetcher.categories(site.apiUrl)
        RedLogger.d(TAG, "${site.name} 返回 ${types.size} 个分类")

        val redTypeIds = types.filter { type ->
            VideoNormalizer.classify(type.name, "", "") != null
        }.map { it.id }
        RedLogger.d(TAG, "${site.name} 匹配到 ${redTypeIds.size} 个红色分类: $redTypeIds")

        val typeIdsToFetch = if (redTypeIds.isNotEmpty()) redTypeIds else listOf(0)

        for (typeId in typeIdsToFetch) {
            var page = 1
            var hasMore = true
            var pageCount = 0

            while (hasMore) {
                PlaybackGate.awaitQuiet()
                val response = try {
                    fetcher.list(site.apiUrl, typeId, page)
                } catch (e: Exception) {
                    RedLogger.e(TAG, "${site.name} typeId=$typeId page=$page 请求失败: ${e.message}", e)
                    break
                }

                if (pageCount == 0) pageCount = response.pageCount
                scanned += response.items.size
                hasMore = page < response.pageCount

                for (item in response.items) {
                    if (scanned <= 3) {
                        RedLogger.d(
                            TAG,
                            "样本视频: ${item.name} | playFrom=${item.playFrom.take(50)} | playUrl=${item.playUrl.take(80)}"
                        )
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
                    val existing = findExistingVideo(dedupKey, item.name, item.year, item.desc)

                    if (existing != null) {
                        if (existing.deleted == 1) {
                            RedLogger.d(TAG, "视频 ${item.name} 已被清退，拒绝入库")
                            rejected++
                            continue
                        }
                        duplicates++
                        val linesAdded = insertPlayLines(existing.id, site.id, item)
                        newLines += linesAdded
                    } else if (db.videoDao().rejectsMovieForm(item.name, episodeCount)) {
                        RedLogger.d(TAG, "《${item.name}》剧集形态已在库，拒收电影形态")
                        rejected++
                    } else if (rejectsSingleEpisode(VideoNormalizer.cleanYear(item.year), episodeCount)) {
                        RedLogger.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 只有一集，不是电视剧，拒收")
                        rejected++
                    } else if (SynopsisGate.rejectsBlankSynopsis(item.desc)) {
                        RedLogger.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 简介为空，拒收")
                        rejected++
                    } else if (SynopsisGate.rejects(context, item.name, item.desc)) {
                        RedLogger.i(TAG, "《${item.name}》简介与片单同名条目零重合，判同名异物拒收")
                        rejected++
                    } else {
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
                if (PlaybackGate.watching) delay(1_500) else if (page % 10 == 0) delay(500)
                if (page > 50) break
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

    private suspend fun findExistingVideo(
        dedupKey: String,
        title: String,
        year: String,
        desc: String
    ): com.redtv.tv.core.data.local.VideoEntity? {
        return db.videoDao().findByDedupKey(dedupKey)
            ?: db.videoDao().findDuplicate(title, VideoNormalizer.cleanYear(year), desc)
    }

    internal suspend fun insertPlayLines(videoId: Long, siteId: Long, item: CmsVideoItem): Int {
        if (item.playUrl.isBlank()) {
            RedLogger.d(TAG, "视频 ${item.name} playUrl 为空，跳过线路插入")
            return 0
        }

        val lineBlobs = splitPlayUrlBlocks(item.playUrl)
        if (lineBlobs.isEmpty()) return 0

        val fromList = item.playFrom.split("$").filter { it.isNotBlank() }
        val lines = lineBlobs.mapIndexed { i, blob ->
            Pair(fromList.getOrNull(i) ?: "线路${i + 1}", parseEpisodes(blob))
        }.filter { it.second.isNotEmpty() }
        if (lines.isEmpty()) return 0

        if (lines.maxOf { EpisodeNaming.blockEpisodeCount(it.second.map { ep -> ep.name }) } <= 1 &&
            db.playLineDao().maxActiveEpisodeIndex(videoId) > 1
        ) {
            RedLogger.d(TAG, "视频 $videoId 是剧集形态，拒收单集线路")
            return 0
        }

        var count = 0
        db.withTransaction {
            for ((lineName, lineEpisodes) in lines) {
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
        RedLogger.d(TAG, "视频 ${item.name} 插入 $count 条线路 (${lines.size} 个线路)")
        return count
    }

    internal fun maxEpisodeCount(item: CmsVideoItem): Int =
        splitPlayUrlBlocks(item.playUrl).maxOfOrNull {
            EpisodeNaming.blockEpisodeCount(parseEpisodes(it).map { ep -> ep.name })
        } ?: 0

    private data class EpisodeEntry(val name: String, val url: String)

    private data class SiteRetryState(
        var consecutiveFailures: Int = 0,
        var nextRetryAtMs: Long = 0L,
        var lastFailureType: String? = null
    ) {
        fun recordFailure(now: Long, failureType: String) {
            consecutiveFailures += 1
            lastFailureType = failureType
            val backoffMs = minOf(30_000L * consecutiveFailures, 60 * 60 * 1000L)
            nextRetryAtMs = now + backoffMs
        }

        fun reset() {
            consecutiveFailures = 0
            nextRetryAtMs = 0L
            lastFailureType = null
        }
    }

    private fun splitPlayUrlBlocks(playUrl: String): List<String> =
        playUrl.split("$$$").filter { it.isNotBlank() }

    private fun parseEpisodes(playUrl: String): List<EpisodeEntry> {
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
}

data class CollectResult(
    val scanned: Int = 0,
    val newVideos: Int = 0,
    val duplicates: Int = 0,
    val newLines: Int = 0,
    val rejected: Int = 0,
    val error: String? = null
)
