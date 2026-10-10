package com.redtv.tv.core.spider

import android.content.Context
import androidx.room.withTransaction
import com.redtv.tv.core.data.LibraryRecovery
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
     * 采一轮（可能只采得动其中一段）。进程级互斥，重复触发直接返回，防止首启重试与定时任务并发双写。
     *
     * 返回结果里 [CollectResult.pausedCursor] 非空就说明这轮还没跑完：断点已落盘、下一段已排上，
     * 调用方既不能按"跑完了"记时间戳，也不该自己再排一张工单。
     */
    suspend fun collectAll(): CollectResult = withContext(Dispatchers.IO) {
        if (!SpiderWriteGate.tryEnter()) {
            android.util.Log.d("CollectorService", "已有采集/回填任务进行中，跳过重复触发")
            return@withContext CollectResult(error = ERR_IN_PROGRESS)
        }
        try {
            // 片库刚被重建、用户还没处置：这时候往里写新片，等于把"要不要找回旧进度"这个选择替用户做掉。
            // 拦在这里而不是只拦排工单，是因为首启那条路（DataInitializer）根本不经过排程器
            if (LibraryRecovery.collectionBlocked(context)) {
                android.util.Log.w("CollectorService", "片库待用户处置，本次采集不启动")
                return@withContext CollectResult(error = ERR_RECOVERY_BLOCKED, verdict = CollectVerdict.NO_SOURCE)
            }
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
            // 一个源都没有，上一段的断点也就没有归属，留着只会让下一轮去接一段不存在的工作
            CollectScheduler.clearRound(context)
            return CollectResult(error = "无可用采集源", verdict = CollectVerdict.NO_SOURCE)
        }
        android.util.Log.i("CollectorService", "发现 ${sites.size} 个活跃源: ${sites.joinToString(", ") { it.name }}")

        val now = System.currentTimeMillis()
        val stored = CollectScheduler.loadRound(context)
        val resumable = stored != null && !CollectRound.roundExpired(stored.startedAt, now)
        if (stored != null && !resumable) {
            android.util.Log.i(
                "CollectorService",
                "上一段的断点已经摊了 ${(now - stored.startedAt) / 3_600_000L} 小时，内容早变了，整轮重开"
            )
        }
        val round = if (resumable) stored!! else RoundState(now, emptyList(), null)
        if (resumable) {
            android.util.Log.i(
                "CollectorService",
                "接着上一段跑：已完 ${round.done.size} 个源" + (round.pending?.let { "，断点在 ${it.outcome.name} typeId=${it.cursor.typeId} 第 ${it.cursor.page} 页" } ?: "")
            )
        }

        var done = round.done
        var pending = round.pending
        // 断点那个源被停用/删掉了：前半段是真采到的，按已结项落账，它也不会再出现在下面的循环里
        val leftover = pending
        if (leftover != null && sites.none { it.id == leftover.siteId }) {
            android.util.Log.i("CollectorService", "断点源（${leftover.outcome.name}）已不在启用列表，前半段按已采结项")
            done += leftover.outcome
            pending = null
        }
        val bankedSiteIds = done.map { it.siteId }.toSet()

        // 段内计时从"这一段"开跑算起，不是从整轮算起：整轮跨段，每段各有一份预算
        val segmentStartedAt = android.os.SystemClock.elapsedRealtime()
        val outOfBudget = { CollectRound.outOfBudget(android.os.SystemClock.elapsedRealtime() - segmentStartedAt) }

        for (site in sites) {
            // 上一段已经算过账的源不再重采：重采写不坏库（按条幂等），但这一轮就永远跑不到下一个源
            if (site.id in bankedSiteIds) continue

            // 存进去的地址在采集时再认一次：库里可能留着收口规则之前的老地址，
            // 发一次注定失败的请求不如直接报"地址不合规"，让这一源在结论里显形
            val badAddress = com.redtv.tv.core.data.SourceSiteRules.addressRejectReason(site.apiUrl)
            if (badAddress != null) {
                android.util.Log.w("CollectorService", "${site.name} 地址不合规，本轮跳过: $badAddress")
                pending = null
                done += SiteOutcome(siteId = site.id, name = site.name, failures = listOf(SiteFailure.BadAddress(badAddress)))
                continue
            }

            val resumed = pending?.takeIf { it.siteId == site.id }
            val run = try {
                collectFromSite(site, resumed?.cursor, outOfBudget)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 让路等待中被取消：断点已在上一段落盘，这一段的账不结，下一段从原断点重来
            } catch (e: Exception) {
                android.util.Log.e("CollectorService", "${site.name} 采集异常中断", e)
                SiteRun(SiteOutcome(siteId = site.id, name = site.name, failures = listOf(SiteFailure.Unreachable(failureReason(e)))), null)
            }
            // 前半段的账带过来相加，否则跨段的源总账会少报（没续跑时前半段是空的，相加不影响）
            val outcome = (resumed?.outcome ?: SiteOutcome(siteId = site.id, name = site.name)).merge(run.outcome)

            val cursor = run.pausedCursor
            if (cursor != null) {
                pending = PendingSite(site.id, cursor, outcome)
                CollectScheduler.saveRound(context, RoundState(round.startedAt, done, pending))
                // 段是主动收的，不是跑完了：结论行和时间戳都不落，剩下的交给下一段
                android.util.Log.i(
                    "CollectorService",
                    "${site.name} 用完本段预算（跑了 ${(android.os.SystemClock.elapsedRealtime() - segmentStartedAt) / 1000} 秒），" +
                        "断点记在 typeId=${cursor.typeId} 第 ${cursor.page} 页，剩下的由下一段续"
                )
                CollectScheduler.scheduleNextSegment(context)
                return CollectResult(
                    scanned = done.sumOf { it.scanned } + outcome.scanned,
                    newVideos = done.sumOf { it.newVideos } + outcome.newVideos,
                    duplicates = done.sumOf { it.duplicates } + outcome.duplicates,
                    newLines = done.sumOf { it.newLines } + outcome.newLines,
                    rejected = done.sumOf { it.rejected } + outcome.rejected,
                    verdict = CollectOutcome.verdict(done + listOf(outcome)),
                    siteOutcomes = done + listOf(outcome),
                    pausedCursor = cursor
                )
            }

            pending = null
            done += outcome
            android.util.Log.i(
                "CollectorService",
                "${site.name} 完成: 扫描${outcome.scanned}, 新增${outcome.newVideos}, " +
                    "重复${outcome.duplicates}, 线路${outcome.newLines}, 拒绝${outcome.rejected}"
            )
        }

        // 整轮跑到头了才结这笔账：断点再留着只会让下一轮接一段不存在的工作
        CollectScheduler.clearRound(context)

        // 结论行只在有问题时出现：全绿的轮次没必要每轮刷一句"没问题"
        CollectOutcome.summary(done)?.let { android.util.Log.w("CollectorService", "本轮采集结果 → $it") }
        val verdict = CollectOutcome.verdict(done)
        android.util.Log.i(
            "CollectorService",
            "全量采集完成[$verdict]: 总计扫描${done.sumOf { it.scanned }}, " +
                "新增${done.sumOf { it.newVideos }}, 重复${done.sumOf { it.duplicates }}, " +
                "线路${done.sumOf { it.newLines }}, 拒绝${done.sumOf { it.rejected }}"
        )

        return CollectResult(
            scanned = done.sumOf { it.scanned },
            newVideos = done.sumOf { it.newVideos },
            duplicates = done.sumOf { it.duplicates },
            newLines = done.sumOf { it.newLines },
            rejected = done.sumOf { it.rejected },
            verdict = verdict,
            siteOutcomes = done
        )
    }

    companion object {
        const val ERR_IN_PROGRESS = "采集进行中"
        const val ERR_RECOVERY_BLOCKED = "片库待处置，暂停采集"

        /**
         * 失败原因要能被日志和结果安全携带：异常 message 常常整段是 URL（含 token/签名），
         * 所以 HTTP 类只留状态码，其余走截断。
         */
        internal fun failureReason(e: Throwable): String = when (e) {
            is CmsHttpException -> "HTTP ${e.code}"
            else -> com.redtv.tv.core.util.LogSafe.message(e.message)
        }
    }

    /** 一个源在本段里的产出：这段的账目 + 因预算用完而留下的断点（null 表示这个源采到头了） */
    private data class SiteRun(val outcome: SiteOutcome, val pausedCursor: CollectCursor?)

    /**
     * 采一个源，从 [startCursor] 指的那一页接上（null 表示从头采），预算用完就带着断点回来。
     *
     * [outOfBudget] 只在页边界问一次：一页最多几秒，问得再稀也不会越过预算；
     * 反过来，贴着系统那道 600 秒才收手就等于把收尾时机交给系统的强杀。
     */
    private suspend fun collectFromSite(
        site: SourceSiteEntity,
        startCursor: CollectCursor?,
        outOfBudget: () -> Boolean
    ): SiteRun {
        val failures = mutableListOf<SiteFailure>()
        var scanned = 0
        var newVideos = 0
        var duplicates = 0
        var newLines = 0
        var rejected = 0
        var stoppedAtPage: Int? = null
        var pageCountUnknown = false
        var pausedCursor: CollectCursor? = null

        // 先获取分类表，确定红色分类的 typeId
        android.util.Log.d("CollectorService", "获取 ${site.name} 分类列表...")
        // 分类表是这个源的入口：拉不到就一片都采不到，必须记成"整源失败"而不是悄悄返回零
        val types = try {
            retryFetch("${site.name} 分类表") { fetcher.categories(site.apiUrl) }
        } catch (e: Exception) {
            android.util.Log.e("CollectorService", "${site.name} 分类表拉不到: ${failureReason(e)}")
            return SiteRun(SiteOutcome(siteId = site.id, name = site.name, failures = listOf(SiteFailure.Unreachable(failureReason(e)))), null)
        }
        android.util.Log.d("CollectorService", "${site.name} 返回 ${types.size} 个分类")

        val redTypeIds = types.filter { type ->
            VideoNormalizer.classify(type.name, "", "") != null
        }.map { it.id }
        android.util.Log.d("CollectorService", "${site.name} 匹配到 ${redTypeIds.size} 个红色分类: $redTypeIds")

        // 如果没有明确的红色分类，则遍历所有页
        val typeIdsToFetch = if (redTypeIds.isNotEmpty()) redTypeIds else listOf(0)

        // 续跑：断点所在分类之前的分类已经算过账，从它起步。断点分类不在这一轮的分类表里
        // （源改了分类）就整个源从第 1 页重来——宁可重采一遍，也不能把没采的分类当成采过了
        var resumeIndex = typeIdsToFetch.indexOf(startCursor?.typeId ?: -1)
        if (startCursor != null && resumeIndex < 0) {
            android.util.Log.i("CollectorService", "${site.name} 断点分类 typeId=${startCursor.typeId} 已不在分类表里，本源从第 1 页重采")
            resumeIndex = -1
        }

        segmentStop@ for ((typeIndex, typeId) in typeIdsToFetch.withIndex()) {
            if (typeIndex < resumeIndex) continue
            var page = if (typeIndex == resumeIndex) startCursor?.page ?: 1 else 1
            var hasMore = true
            var pageCount = 0

            while (hasMore) {
                val response = try {
                    retryFetch("${site.name} typeId=$typeId page=$page") { fetcher.list(site.apiUrl, typeId, page) }
                } catch (e: Exception) {
                    android.util.Log.e("CollectorService", "${site.name} typeId=$typeId page=$page 请求失败: ${failureReason(e)}")
                    // 一页拿不到就放弃这个分类剩下的所有页：这一截内容是缺的，得跟着结果报出去
                    failures += SiteFailure.Interrupted(typeId, page, failureReason(e))
                    break
                }

                if (pageCount == 0) {
                    pageCount = response.pageCount
                    // 源没报总页数：只能按"第一页拿到几算几"，这一轮的完整性要单独打个折
                    if (pageCount <= 0) pageCountUnknown = true
                }
                scanned += response.items.size
                hasMore = page < response.pageCount

                for (item in response.items) {
                    // 采样日志：每源前3个视频打印 playUrl 状态。地址只留主机，播放地址带鉴权参数
                    if (scanned <= 3) {
                        android.util.Log.d(
                            "CollectorService",
                            "样本视频: ${item.name} | playFrom=${item.playFrom.take(50)} | playUrl=${com.redtv.tv.core.util.LogSafe.url(item.playUrl)}"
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
                if (page > PageWindow.MAX_PAGES) {
                    // 触顶不能悄悄走：还有后续页没拿就是缺了一截，得跟着结果报出去
                    if (stoppedAtPage == null && PageWindow.hitCap(page - 1, pageCount)) {
                        android.util.Log.w(
                            "CollectorService",
                            "${site.name} typeId=$typeId 第 ${PageWindow.MAX_PAGES} 页触顶，源报共 $pageCount 页，剩下的本轮没采"
                        )
                        stoppedAtPage = page - 1
                    }
                    break
                }
                // 预算只在这一处问：还有下一页要跑却已经到线，就带着断点收段，剩下的留给下一段
                if (hasMore && outOfBudget()) {
                    pausedCursor = CollectCursor(site.id, typeId, page)
                    break@segmentStop
                }
            }
        }

        return SiteRun(
            SiteOutcome(
                siteId = site.id,
                name = site.name,
                scanned = scanned,
                newVideos = newVideos,
                duplicates = duplicates,
                newLines = newLines,
                rejected = rejected,
                failures = failures,
                stoppedAtPage = stoppedAtPage,
                pageCountUnknown = pageCountUnknown
            ),
            pausedCursor
        )
    }

    /**
     * 一次 CMS 读请求的有界重试。重试前都要再过一次看片闸：用户正在看片时，
     * 退避的这几秒同样要给播放让路，不能让重试插队。
     *
     * 只对读操作使用——采集路径上的写都是按条幂等 upsert，重试整页不会重复入库。
     */
    private suspend fun <T> retryFetch(what: String, read: suspend () -> T): T {
        var lastError: Exception? = null
        for (attempt in 1..PageWindow.ATTEMPTS) {
            if (attempt > 1) {
                android.util.Log.w("CollectorService", "$what 第 $attempt 次尝试（共 ${PageWindow.ATTEMPTS} 次）")
                delay(PageWindow.backoffMs(attempt - 1))
            }
            PlaybackGate.awaitQuiet()
            try {
                return read()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 让路等待中被取消不是"这次尝试失败"，整轮照旧中止
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError!!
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
    val error: String? = null,
    /**
     * 逐源判定的结论：error 只装"没源/被互斥挡住"这类配置问题，源挂没挂看这里。
     * [pausedCursor] 非空时它只是"截至这一段"的临时账，这轮还没定案。
     */
    val verdict: CollectVerdict = CollectVerdict.ALL_OK,
    val siteOutcomes: List<SiteOutcome> = emptyList(),
    /** 本段用完预算停下的位置：非 null 表示这轮没跑完，剩下的由下一段接着采 */
    val pausedCursor: CollectCursor? = null
)
