package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import coil.Coil
import com.redtv.tv.DeviceId
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.ReviewRow
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoBriefRow
import com.redtv.tv.core.spider.DoubanDoulist
import com.redtv.tv.core.spider.FilterChannel
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.FilterModelSource
import com.redtv.tv.core.spider.FilterSuspect
import com.redtv.tv.core.spider.SynopsisGate
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private const val TAG = "LocalRepository"

/** 测速节流：同一部 12 小时内不重测（用户口径） */
private const val SPEED_TEST_INTERVAL_MS = 12 * 60 * 60 * 1000L

/** 与 DeviceId 共用同一个 prefs 文件，键前缀带上 videoId */
private const val PREF = "redtv"
private const val SPEED_TESTED_KEY = "line_speed_"

/** 复查一页最多列这么多条：遥控器整页滚着看，再多就不是给人逐条判的了 */
private const val REVIEW_PAGE_LIMIT = 100

/** 清退/游标推进都打这一行，装机取证时一眼对上 */
private const val REVIEW_TAG = "Review"

/**
 * 卡片还在、详情已下架（后台清退与首页渲染并发时才会撞上）：
 * 墓碑是永久的，"重新加载"不可能成功，必须和真正的读库失败区分开，否则用户只会反复按重试。
 */
class VideoGoneException(val videoId: Long) : Exception("视频已下架: $videoId")

class LocalRepository(
    private val context: Context
) {
    private val db by lazy { AppDatabase.getDatabase(context) }
    private val deviceId by lazy { DeviceId.get(context) }
    private val speedPrefs by lazy { context.getSharedPreferences(PREF, Context.MODE_PRIVATE) }
    /** 同一个 prefs 文件（getSharedPreferences 按文件名缓存，拿到的就是同一个实例） */
    private val reviewPrefs by lazy { context.getSharedPreferences(PREF, Context.MODE_PRIVATE) }

    /** 检查数据库是否已初始化（有视频数据） */
    suspend fun isInitialized(): Boolean = withContext(Dispatchers.IO) {
        db.videoDao().countActive() > 0
    }

    /**
     * 数据层统一出口：切 IO 线程、失败转 Result 并留日志。
     * 取消不是失败，必须原样抛出，否则上层协程取消不掉。
     */
    private suspend fun <T> ioResult(op: String, block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "$op 失败", e)
                Result.failure(e)
            }
        }

    // ---- 首页一屏数据（轮播 + 最新入库 + 继续观看 + 全部影视）----
    suspend fun getHomeScreen(): Result<HomeScreenDto> = ioResult("getHomeScreen") {
        val latest = db.videoDao().getLatestBrief(24)

        val targets = db.targetDao().getFeatured(12)
        val featured = if (targets.isEmpty()) {
            latest.take(12)
        } else {
            // 片单顺序即展示顺序，批量取回后按入参重排
            val byId = briefByIds(targets.map { it.videoId })
            targets.mapNotNull { byId[it.videoId] }
        }

        val progresses = db.progressDao().getRecent(deviceId, WatchProgressRules.CONTINUE_WATCH_SCAN)
        // 判完的要扫全量进度，不能只看续播那一窗（看完的剧往往早就看完了）
        val watched = db.progressDao().getAllForDevice(deviceId).watchPointsByVideo()
        // 「全部影视」的滤在这一步就做完（取键 → id 目录），因为分页窗口必须与最终下标严格对齐；
        // 轮播与最新入库走 hideFinishedInHome。三栏只有这两个入口，"某一栏漏过"由 HomeFinishedFilterTest 逐栏钉住
        WatchProgressRules.hideFinishedInHome(
            HomeScreenDto(
                featured = featured.map { it.toDto() },
                latest = latest.map { it.toDto() },
                continueWatch = WatchProgressRules.continueWatch(toProgressItems(progresses)),
                catalogIds = WatchProgressRules.catalogIdsOf(db.videoDao().getCatalogKeys(), watched)
            ),
            watched
        )
    }

    /**
     * 首页网格按下标窗口回表取卡面：只把这几十条 id 交给 SQL，不再整库取回。
     *
     * 返回顺序与入参 ids 一致；查不到的（下架、墓碑）直接缺席，**补占位由调用方负责**
     * （CatalogIdPagingSource）——页长钉死才能让焦点恢复算出的行下标与实际组合出来的格子对上。
     * 这里不套 ioResult：Room 的 suspend 查询自己切线程，异常要让 Paging 框架收成 LoadState.Error
     * （保留已加载的页、只让这一窗变灰），套成 Result 反而把它吞成静默空页。
     */
    suspend fun catalogCards(ids: List<Long>): List<VideoBriefDto> =
        if (ids.isEmpty()) emptyList()
        else briefByIds(ids).let { byId -> ids.mapNotNull { byId[it]?.toDto() } }

    /** videoId → 判"看完"要用的那三个数；同一条片只有本设备一行进度（UNIQUE(device_id, video_id)） */
    private fun List<com.redtv.tv.core.data.local.WatchProgressEntity>.watchPointsByVideo():
        Map<Long, WatchProgressRules.WatchPoint> =
        associate { it.videoId to WatchProgressRules.WatchPoint(it.episodeIndex, it.positionSec, it.durationSec) }

    /** 批量取卡片：Room 对空集合会生成非法的 IN ()，先挡掉 */
    private suspend fun briefByIds(ids: List<Long>): Map<Long, VideoBriefRow> =
        if (ids.isEmpty()) emptyMap() else db.videoDao().getBriefByIds(ids).associateBy { it.id }

    /** 进度行 → 继续观看卡片：一次批量取回，逐条 getById 是 N+1（播放中每 15 秒就发射一次） */
    private suspend fun toProgressItems(progresses: List<com.redtv.tv.core.data.local.WatchProgressEntity>): List<ProgressItemDto> {
        val videoById = briefByIds(progresses.map { it.videoId })
        return progresses.mapNotNull { progress ->
            videoById[progress.videoId]?.let { video ->
                ProgressItemDto(
                    videoId = video.id,
                    title = video.title,
                    coverUrl = video.coverUrl,
                    category = video.category,
                    episodeIndex = progress.episodeIndex,
                    positionSec = progress.positionSec,
                    durationSec = progress.durationSec,
                    finished = WatchProgressRules.isFinished(
                        episodeIndex = progress.episodeIndex,
                        episodeCount = video.episodeCount,
                        positionSec = progress.positionSec,
                        durationSec = progress.durationSec
                    )
                )
            }
        }
    }

    // ---- 详情数据 ----
    suspend fun getDetail(videoId: Long): Result<VideoDetailDto> = ioResult("getDetail") {
        val video = db.videoDao().getById(videoId) ?: throw VideoGoneException(videoId)

        val backupSiteIds = db.sourceSiteDao().getBackupIds().toSet()
        val lines = db.playLineDao().getByVideoId(videoId)
            .groupBy { LineKey.format(it.sourceSiteId, it.lineName) }
            .map { (groupKey, episodes) ->
                val first = episodes.first()
                (first.sourceSiteId in backupSiteIds) to LineDto(
                    lineKey = groupKey,
                    // 显示名才需要兜底，key 里不掺（见 LineKey）
                    lineName = first.lineName ?: "line${first.sourceSiteId}",
                    weight = episodes.maxOf { it.weight },
                    episodes = episodes.map { ep ->
                        EpisodeDto(
                            episodeIndex = ep.episodeIndex,
                            episodeName = ep.episodeName
                        )
                    }
                )
            }
            // 备用源整段排在主源后面（用户裁定③）：播放器在没有记住线路时取第一条当默认线路，
            // 这一段序就是"备用只在紧急情况下顶上"的落点
            .sortedWith(compareBy({ it.first }, { -it.second.weight }))
            .map { it.second }

        val progress = db.progressDao().getProgress(deviceId, videoId)

        VideoDetailDto(
            id = video.id,
            title = video.title,
            year = video.year,
            category = video.category,
            area = video.area,
            coverUrl = video.coverUrl,
            description = video.description,
            lines = lines,
            resumeEpisodeIndex = progress?.episodeIndex,
            resumePositionSec = progress?.positionSec,
            resumeLineKey = progress?.lineKey
        )
    }

    /** 下架兜底用：只取片名（含墓碑行）；查不到返回 null，由提示条的无片名文案兜住 */
    suspend fun getTitle(videoId: Long): String? = ioResult("getTitle") {
        db.videoDao().getTitleById(videoId)
    }.getOrNull()

    /** 详情页返回时补读续播点：单行索引点查。不重拉线路——整页重载会把用户已选线路和焦点闪回去 */
    suspend fun getResumePoint(videoId: Long): Result<WatchResumeDto?> = ioResult("getResumePoint") {
        db.progressDao().getProgress(deviceId, videoId)?.let {
            WatchResumeDto(episodeIndex = it.episodeIndex, positionSec = it.positionSec, lineKey = it.lineKey)
        }
    }

    // ---- 线路测速选优（SPEED-1）----

    /** 同一部 12 小时内不重测：老人来回翻片单，不能每次都把带宽喂给测速。prefs 首读是磁盘活，别卡主线程 */
    suspend fun shouldSpeedTest(videoId: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        withContext(Dispatchers.IO) {
            nowMs - speedPrefs.getLong(SPEED_TESTED_KEY + videoId, 0L) >= SPEED_TEST_INTERVAL_MS
        }

    /** 候选线路各取一个播放地址：优先测用户接下来真会看的那一集（续播点），没有就测最早一集 */
    suspend fun getLineCandidates(videoId: Long): Result<List<LineCandidateDto>> =
        ioResult("getLineCandidates") {
            val episode = db.progressDao().getProgress(deviceId, videoId)?.episodeIndex
                ?: db.playLineDao().minActiveEpisodeIndex(videoId)
            db.playLineDao().getByEpisode(videoId, episode)
                .groupBy { LineKey.format(it.sourceSiteId, it.lineName) }
                .map { (key, rows) -> LineCandidateDto(lineKey = key, playUrl = rows.first().playUrl) }
        }

    /** 名次写进 weight + 记下本轮测速时刻。weight 用绝对值，见 [com.redtv.tv.core.player.LineSpeed] */
    suspend fun applySpeedResult(videoId: Long, weights: Map<String, Int>, testedAtMs: Long): Result<Unit> =
        ioResult("applySpeedResult") {
            weights.forEach { (key, weight) ->
                val parsed = LineKey.parse(key)
                if (parsed == null) {
                    Log.w(TAG, "线路 key 非法，跳过测速写权: $key")
                } else {
                    val (siteId, lineName) = parsed
                    db.playLineDao().setWeight(videoId, siteId, lineName, weight, testedAtMs)
                }
            }
            speedPrefs.edit().putLong(SPEED_TESTED_KEY + videoId, testedAtMs).apply()
            Unit
        }

    // ---- 采后复查（REVIEW-TOOL）----

    /**
     * 上次复查的游标。从没复查过时用**首次安装时刻**：预置片库那 876 部的 create_time 是打包机上
     * 采集的时间，必然早于装机时刻，所以这条基线天然把自带片挡在门外，只露出设备自己采回来的。
     */
    suspend fun reviewSinceMs(): Long = withContext(Dispatchers.IO) {
        val mark = reviewPrefs.getLong(ReviewCursor.KEY, 0L)
        if (mark > 0L) mark else installTimeMs()
    }

    private fun installTimeMs(): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
    }.getOrDefault(0L)

    /**
     * 设置页那一行报的「待查几部」：与复查页**同一判据、同一扇窗**。
     *
     * 判据是 [isDoubtful]（模型分到线或证据有缺口），窗口是 [ReviewWindow.SCAN_LIMIT] 条——
     * 数字必须和点进去看到的那一页对得上，否则页面上写着 3 部、进去却是空的。
     * 打分也一样必须同源：这一版模型**以简介为主**，所以扫描窗里连简介一起取（`getReviewKeys`
     * 的投影宽度与 `getReviewRows` 逐字相同，由 `ReviewSynopsisWiringTest` 钉住）——
     * 一边按简介打分、一边只按题名打分，同一个条目就能算出两个分，那一行数字立刻对不上页面。
     * 仍然不拉的是 category 与两条线路子查询。
     *
     * 模型没装好时退回今天那句口径：游标之后有几条活条目就报几部（页面这时也不筛）。
     */
    suspend fun countReviewPending(): Result<Int> = ioResult("countReviewPending") {
        val since = reviewSinceMs()
        val model = FilterModelSource.model(context)
        if (model.weights.isEmpty()) return@ioResult db.videoDao().countReviewRows(since)
        db.videoDao().getReviewKeys(since, ReviewWindow.SCAN_LIMIT).count { key ->
            isDoubtful(
                score = model.score(FilterInput(key.title, key.synopsis.orEmpty())),
                needsAttention = needsAttentionOf(
                    key.title,
                    doubanListed = DoubanDoulist.listed(context, key.title, key.year),
                    synopsisListed = SynopsisGate.listed(context, key.title)
                )
            )
        }
    }

    /**
     * 一页复查队列（最早在前）：只列模型拿不准的新增，其余行只是被"看过"。
     *
     * 装了这一版模型（权重非空）就扫一窗 [ReviewWindow.SCAN_LIMIT] 列，由 [ReviewWindow.pick]
     * 挑出存疑项、并给出游标该停在哪一行；模型没装好时退回今天的行为——一页装多少看多少，不筛。
     * 两种路径都多取一条，只为判断"后面还有没有"，那一条不列给人看、也不进游标。
     */
    suspend fun getReviewQueue(limit: Int = REVIEW_PAGE_LIMIT): Result<ReviewQueueDto> =
        ioResult("getReviewQueue") {
            val since = reviewSinceMs()
            val model = FilterModelSource.model(context)
            val modelMissing = model.weights.isEmpty()
            val queryLimit = ReviewWindow.queryLimit(modelMissing, limit)
            val rows = db.videoDao().getReviewRows(since, queryLimit).map { it.toReviewDto(model) }
            val picked = ReviewWindow.pick(rows, pageLimit = limit, modelMissing = modelMissing)
            ReviewQueueDto(
                items = picked.items,
                sinceMs = since,
                truncated = picked.truncated,
                scannedUntilMs = picked.scannedUntilMs,
                modelMissing = modelMissing
            )
        }

    /**
     * 逐条清退：与开机迁移同一套墓碑口径（deleted=1 且 status=0、线路同一时间戳跟着软删、
     * 观看痕迹一起清，见 HIST-2）。dedup_key 留在墓碑行上，采集端命中即永久拒收，所以退掉不会再被采回来。
     *
     * 一次只退用户按了确定的那一条。批量默认勾选不做——删除类操作的守卫要用户原话。
     *
     * 不持 SpiderWriteGate：这里是用户主动动作下的短事务，而采集/回填写线路时已各自跳过
     * `deleted == 1` 的墓碑行（见 CollectorService 与 TargetBackfillService 的 existing.deleted 分支），
     * 错过闸门也不会把已清退的线路写回来。
     */
    suspend fun purgeReviewed(videoId: Long): Result<Int> = ioResult("purgeReviewed") {
        val now = System.currentTimeMillis()
        var linesDropped = 0
        db.withTransaction {
            linesDropped = db.playLineDao().softDeleteAllForVideo(videoId, now)
            db.videoDao().markTombstone(videoId, now)
            db.progressDao().deleteProgressOfPurged()
        }
        Log.i(REVIEW_TAG, "复查清退 videoId=$videoId，线路 -$linesDropped")
        linesDropped
    }

    /**
     * 「本次复查已完成」：把游标写到调用方算好的 [mark]。
     *
     * 队列按入库时间升序扫一窗，`mark` 是**眼睛扫到的最后一行**（[ReviewQueueDto.scannedUntilMs]）：
     * 推到这里，下一轮 `> mark` 正好接上还没看过的行（DEF-R-A / A2）。若改成 DESC、推到全库最新、
     * 或拿展示项的最大时间当边界，都会有行被永久压在游标下面——展示项是筛过的，不等于扫过的。
     * 取哪一条由仓库算、页面只管原样推（见 `ReviewViewModel.markDone`），这里只负责落盘。
     */
    suspend fun markReviewDone(mark: Long): Result<Unit> = ioResult("markReviewDone") {
        reviewPrefs.edit().putLong(ReviewCursor.KEY, mark).apply()
        Log.i(REVIEW_TAG, "复查游标推到 $mark")
        Unit
    }

    /** 拦停分区（阶段二的账本）：出厂阈值不可达，今天这一页永远是空的 */
    suspend fun getBlockedPage(limit: Int = BLOCKED_PAGE_LIMIT): Result<BlockedPageDto> =
        ioResult("getBlockedPage") {
            val rows = db.videoDao().getBlockedRows(limit)
            BlockedPageDto(
                items = rows.map {
                    BlockedItemDto(
                        videoId = it.id, title = it.title, year = it.year.orEmpty(),
                        lineCount = it.lineCount, collectedAt = it.createTime
                    )
                },
                total = db.videoDao().countBlockedRows()
            )
        }

    /**
     * 放行：**不做二次确认**，与"清退"恰好相反。清退是删除类动作，用户原话要"守卫"；
     * 放行只是把一条不露出的条目放回片库，风险方向不同，加确认只会让人多点一次遥控器。
     *
     * 返回值说"到底改了几行"：`true` = UPDATE 命中一行，它现在活了；`false` = 影响 0 行
     * （这一条早就不是拦停态，或根本不是这一条），片库没动。把 0 行也报成功，页面就会对用户
     * 说"已放行"而库里什么都没变——那是撒谎，不是无害的近似。
     */
    suspend fun releaseBlocked(videoId: Long): Result<Boolean> = ioResult("releaseBlocked") {
        val changed = db.videoDao().releaseBlocked(videoId)
        Log.i(REVIEW_TAG, "放行 videoId=$videoId 影响 $changed 行")
        changed > 0
    }

    private suspend fun ReviewRow.toReviewDto(model: FilterModel): ReviewItemDto {
        val s = model.suspectOf(FilterInput(title, synopsis.orEmpty()))
        return ReviewItemDto(
            videoId = id,
            title = title,
            year = year.orEmpty(),
            synopsis = synopsis.orEmpty(),
            category = category.orEmpty(),
            sourceName = sourceName.orEmpty(),
            lineCount = lineCount,
            episodeCount = episodeCount,
            collectedAt = createTime,
            doubanListed = DoubanDoulist.listed(context, title, year),
            synopsisListed = SynopsisGate.listed(context, title),
            notRedScore = s.score,
            notRedReason = s.reason,
            notRedReasonSource = reasonSource(s, model)
        )
    }

    // ---- 播放请求（直连上游，无 token）----
    suspend fun requestPlay(videoId: Long, episodeIndex: Int, lineKey: String?): Result<PlayUrlInfo> =
        ioResult("requestPlay") {
            val candidates = if (lineKey != null) {
                // 指定线路：按 key 整体比对，NULL 线路名也能命中
                db.playLineDao().getByEpisode(videoId, episodeIndex)
                    .filter { LineKey.matches(lineKey, it.sourceSiteId, it.lineName) }
            } else {
                db.playLineDao().getCandidates(videoId, episodeIndex)
            }

            if (candidates.isEmpty()) throw NoSuchElementException("无可用线路: video=$videoId ep=$episodeIndex")

            val selected = candidates.first()
            PlayUrlInfo(
                playUrl = selected.playUrl,
                episodeIndex = selected.episodeIndex,
                episodeName = selected.episodeName,
                lineKey = LineKey.format(selected.sourceSiteId, selected.lineName)
            )
        }

    // ---- 进度上报 ----
    /** reportAtMs 由调用方在上报那一刻取（默认值在同步调用点求值，不进协程），用于 DAO 的单调守卫 */
    suspend fun reportProgress(
        videoId: Long,
        episodeIndex: Int,
        positionSec: Int,
        durationSec: Int,
        lineKey: String?,
        reportAtMs: Long = System.currentTimeMillis()
    ): Result<Unit> = ioResult("reportProgress") {
        db.progressDao().reportMonotonic(
            deviceId = deviceId,
            videoId = videoId,
            episodeIndex = episodeIndex,
            positionSec = positionSec,
            durationSec = durationSec,
            lineKey = lineKey,
            updateTime = reportAtMs
        )
    }

    // ---- 线路失败反馈（本地降权）----
    suspend fun reportLineFail(videoId: Long, lineKey: String, certRejected: Boolean = false): Result<Unit> =
        ioResult("reportLineFail") {
            val parsed = LineKey.parse(lineKey)
            if (parsed == null) {
                Log.w(TAG, "线路 key 非法，跳过降权: $lineKey")
            } else {
                val (siteId, lineName) = parsed
                if (certRejected) {
                    // 证书不可信是"这台主机当前所有人都不该走"，写绝对值才能盖掉此前测速给的名次；
                    // 下次测速/恢复探测会重新给分
                    db.playLineDao().setWeight(
                        videoId = videoId,
                        siteId = siteId,
                        lineName = lineName,
                        weight = PlayLineEntity.CERT_WEIGHT
                    )
                } else {
                    db.playLineDao().updateWeight(
                        videoId = videoId,
                        siteId = siteId,
                        lineName = lineName,
                        delta = -PlayLineEntity.WEIGHT_DECAY
                    )
                }
            }
            Unit
        }

    // ---- 继续观看（Flow 用于实时刷新）----
    /**
     * 整条链都要 flowOn(IO)：map 里的 toProgressItems 还要回库查卡片，而 map 默认跑在收集端
     * （HomeViewModel 的 Main）；进度每 15 秒写一次，等于播放期间反复在主线程读库。
     * 建流本身也放进 flow{} 里延后求值，否则 deviceId 的 SharedPreferences 首读会卡在 Main。
     */
    fun getContinueWatchFlow(): Flow<List<ProgressItemDto>> =
        flow {
            emitAll(
                db.progressDao().getRecentFlow(deviceId, WatchProgressRules.CONTINUE_WATCH_SCAN)
                    .map { WatchProgressRules.continueWatch(toProgressItems(it)) }
            )
        }.flowOn(Dispatchers.IO)

    /** 设置页「已看完」：进度行不删，看完的只是从首页挪到这里，所以这里要扫全量而不是最近若干条 */
    suspend fun getFinishedWatch(): Result<List<ProgressItemDto>> = ioResult("getFinishedWatch") {
        toProgressItems(db.progressDao().getAllForDevice(deviceId)).filter { it.finished }
    }

    // ---- 设置页：影视接口 ----
    suspend fun getSourceSites(): Result<List<SourceSiteDto>> = ioResult("getSourceSites") {
        db.sourceSiteDao().getAllActive().map { SourceSiteDto(id = it.id, name = it.name, apiUrl = it.apiUrl) }
    }

    /**
     * 保存即止，不触发采集（用户口径"存下来，不自动采集"）：新地址要等下一轮播放稳定期的定时采集才生效。
     *
     * 返回 null 表示已写入，否则是给老人看的那句拒收原因。tb_source_site 没有唯一索引，
     * 查重靠 check-then-insert——读与写收进同一事务，两个入口并发时不会各读各的、各插一行。
     */
    suspend fun addSourceSite(name: String, apiUrl: String): String? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val existing = db.sourceSiteDao().getAllActive().map { it.apiUrl }
            SourceSiteRules.validate(name, apiUrl, existing.toSet())?.let { return@withTransaction it }
            val rowId = db.sourceSiteDao().insert(
                SourceSiteEntity(name = name.trim(), apiUrl = apiUrl.trim())
            )
            // autoGenerate 主键下 IGNORE 几乎不会命中，真命中了说明地址已经落过两行，说清楚比静默成功好
            if (rowId <= 0) "这个地址已经添加过了" else null
        }
    }

    // ---- 设置页：存储 ----
    suspend fun getStorageStats(): Result<StorageDto> = ioResult("getStorageStats") {
        StorageDto(imageCacheBytes = dirSizeBytes(imageCacheDir()), libraryBytes = libraryBytes())
    }

    /**
     * 只清海报图片缓存。数据库文件是片库本身（唯一一份，重装就没了），绝不能混进"清理缓存"。
     * 走 Coil 自己的 DiskCache.clear()，它同时维护缓存索引；索引不在才退化成直接删目录。
     */
    suspend fun clearImageCache(): Result<Unit> = ioResult("clearImageCache") {
        val cache = Coil.imageLoader(context).diskCache
        if (cache != null) cache.clear() else imageCacheDir().deleteRecursively()
        Unit
    }

    /** Coil 默认落在 cacheDir/image_cache；拿不到它的目录对象时按同一个约定名兜底 */
    private fun imageCacheDir(): File =
        Coil.imageLoader(context).diskCache?.directory?.toFile()
            ?: File(context.cacheDir, "image_cache")

    private fun libraryBytes(): Long {
        val base = context.getDatabasePath(AppDatabase.DB_NAME)
        return listOf(base, File("${base.path}-wal"), File("${base.path}-shm")).sumOf { it.length() }
    }

    private fun dirSizeBytes(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    data class PlayUrlInfo(
        val playUrl: String,
        val episodeIndex: Int,
        val episodeName: String?,
        val lineKey: String
    )

    companion object {
        /** 拦停分区一页最多列这么多条：与复查页同族，再多就不是给人逐条点的了 */
        private const val BLOCKED_PAGE_LIMIT = 50
    }
}

// ---- 扩展函数 ----
private fun com.redtv.tv.core.data.local.VideoBriefRow.toDto(): VideoBriefDto = VideoBriefDto(
    id = this.id,
    title = this.title,
    year = this.year,
    category = this.category,
    coverUrl = this.coverUrl,
    episodeCount = this.episodeCount
)

/**
 * 角标那句「证据是从哪儿来的」的唯一出处（[ReviewItemDto.notRedReasonSource]）。
 *
 * 四级而不是两级，因为 `title_fallback` 与 `title` 的**分数一模一样**、人的处置却正好相反：
 * - `synopsis`：简介通道命中——判据是剧情简介，题名看着再红也不相干；
 * - `title_fallback`：盒子装了会看简介的模型，但**这一条**的简介不足
 *   [com.redtv.tv.core.spider.FilterFeatures.DESC_MIN_CHARS] 字，才退回题名——该去补简介，别急着清退；
 * - `title`：装的是旧模型（权重段里没有一片 `d:`），压根没有简介通道——那是换包/重训的事，不是这一条片子的事；
 * - 空串：没算（模型没装或读坏，[FilterModel.UNSCORED]），页面不挂角标。
 *
 * 压成一级的话，第二种会被读成第三种，而这一行字是复查页上唯一说清"该动哪一边"的地方。
 */
internal fun reasonSource(s: FilterSuspect, model: FilterModel): String = when {
    s.score < 0.0 -> ""
    s.channel == FilterChannel.SYNOPSIS -> "synopsis"
    model.hasDescChannel -> "title_fallback"
    else -> "title"
}
