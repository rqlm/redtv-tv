package com.redtv.tv.core.spider

import android.content.Context
import androidx.room.withTransaction
import com.redtv.tv.core.data.LibraryRecovery
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.common.EpisodeNaming
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Mod1Scorer
import com.redtv.tv.core.common.SpiderWriteGate
import com.redtv.tv.core.common.VideoNormalizer
import com.redtv.tv.core.common.rejectsSingleEpisode
import com.redtv.tv.core.data.local.VideoEntity
import com.redtv.tv.core.util.RedLogger
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * CMS 数据采集服务：从配置的订阅源拉取视频并清洗入库
 */
class CollectorService(
    private val context: Context,
    private val fetcher: CmsFetcher = CmsFetcher(),
    /** 证书普查注入口：生产按需现建。**必须放在 databaseProvider 之前**，否则调用方的尾随 lambda 会绑到这里 */
    private val certCensus: CertCensus? = null,
    /** 单测注入口：生产恒走 [AppDatabase.getDatabase] */
    private val databaseProvider: () -> AppDatabase = { AppDatabase.getDatabase(context) },
    /** 采集节奏策略：空页复核/页间延迟/采样条数/源站退避的字面量原先散落在此类，现收敛到 [CollectorPolicy.DEFAULT] */
    private val policy: CollectorPolicy = CollectorPolicy.DEFAULT,
) {
    private val db by lazy { databaseProvider() }

    private val census: CertCensus by lazy { certCensus ?: CertCensus(context, database = { db }) }

    /** 本段拦停数：实例字段，分段续跑每段归零（口径见 BLOCK_QUOTA_PER_ROUND） */
    private var blockedSoFar = 0

    /** 本段"命中非红但配额已用满、照收入库"的条数：与 blockedSoFar 同为每段口径，跨段不结转 */
    private var overQuotaSoFar = 0

    /** 源站连续失败冷却（远端引入）：失败过的源站按指数退避跨轮跳过，避免每轮反复撞同一挂站点 */
    private val retryStateBySite = mutableMapOf<Long, SiteRetryState>()

    /**
     * 采一轮（可能只采得动其中一段）。进程级互斥，重复触发直接返回，防止首启重试与定时任务并发双写。
     *
     * 返回结果里 [CollectResult.pausedCursor] 非空就说明这轮还没跑完：断点已落盘、下一段已排上，
     * 调用方既不能按"跑完了"记时间戳，也不该自己再排一张工单。
     */
    suspend fun collectAll(): CollectResult = withContext(Dispatchers.IO) {
        if (!SpiderWriteGate.tryEnter()) {
            RedLogger.w(TAG, "已有采集/回填任务进行中，跳过重复触发")
            return@withContext CollectResult(error = ERR_IN_PROGRESS)
        }
        try {
            // 片库刚被重建、用户还没处置：这时候往里写新片，等于把"要不要找回旧进度"这个选择替用户做掉。
            // 拦在这里而不是只拦排工单，是因为首启那条路（DataInitializer）根本不经过排程器
            if (LibraryRecovery.collectionBlocked(context)) {
                RedLogger.w("CollectorService", "片库待用户处置，本次采集不启动")
                return@withContext CollectResult(error = ERR_RECOVERY_BLOCKED, verdict = CollectVerdict.NO_SOURCE)
            }
            collectAllOnce()
        } finally {
            SpiderWriteGate.leave()
        }
    }

    private suspend fun collectAllOnce(): CollectResult {
        RedLogger.i(TAG, "开始全量采集")
        val sites = db.sourceSiteDao().getAllActive()
        if (sites.isEmpty()) {
            RedLogger.w("CollectorService", "无可用采集源")
            // 一个源都没有，上一段的断点也就没有归属，留着只会让下一轮去接一段不存在的工作
            CollectScheduler.clearRound(context)
            return CollectResult(error = "无可用采集源", blocked = blockedSoFar, verdict = CollectVerdict.NO_SOURCE)
        }
        RedLogger.i(TAG, "发现 ${sites.size} 个活跃源: ${sites.joinToString(", ") { it.name }}")

        val now = System.currentTimeMillis()
        val stored = CollectScheduler.loadRound(context)
        // 断点只认"有没有这一轮"，不认它摊了多久（用户裁定①取消 12 小时整轮过期）：
        // 深采一轮本来就要跨很多段，过期重开等于把铺到底的那几千页白跑
        val round = if (stored != null) stored else RoundState(System.currentTimeMillis(), emptyList(), null)
        if (stored != null) {
            RedLogger.i(
                "CollectorService",
                "接着上一段跑：已完 ${round.done.size} 个源" + (round.pending?.let { "，断点在 ${it.outcome.name} typeId=${it.cursor.typeId} 第 ${it.cursor.page} 页" } ?: "")
            )
        }

        var done = round.done
        var pending = round.pending
        // 断点那个源被停用/删掉了：前半段是真采到的，按已结项落账，它也不会再出现在下面的循环里
        val leftover = pending
        if (leftover != null && sites.none { it.id == leftover.siteId }) {
            RedLogger.i("CollectorService", "断点源（${leftover.outcome.name}）已不在启用列表，前半段按已采结项")
            done += leftover.outcome
            pending = null
        }
        val bankedSiteIds = done.map { it.siteId }.toSet()

        // 段内计时从"这一段"开跑算起，不是从整轮算起：整轮跨段，每段各有一份预算
        val segmentStartedAt = android.os.SystemClock.elapsedRealtime()
        val outOfBudget = { CollectRound.outOfBudget(android.os.SystemClock.elapsedRealtime() - segmentStartedAt) }

        // 证书普查按主机跑（库内 5.4 万条线路只在 53 台主机上）：每段最多 12 台 / 30 秒，
        // 放在源循环之前，让本段新采的线路也能按刚判坏的主机直接定权
        census.runInSegment(outOfBudget)

        for (site in sites) {
            // 上一段已经算过账的源不再重采：重采写不坏库（按条幂等），但这一轮就永远跑不到下一个源
            if (site.id in bankedSiteIds) continue

            // 源站冷却（远端引入）：连续失败过的源站按指数退避跳过，别每段都撞同一堵墙
            val retryState = retryStateBySite.getOrPut(site.id) {
                SiteRetryState(
                    backoffBaseMs = policy.siteFailBackoffBaseMs,
                    backoffMaxMs = policy.siteFailBackoffMaxMs
                )
            }
            if (retryState.nextRetryAtMs > now) {
                RedLogger.i(
                    "CollectorService",
                    "源站 ${site.name} 处于冷却（类型=${retryState.lastFailureType ?: "unknown"}, " +
                        "连续失败${retryState.consecutiveFailures}次, 剩余${retryState.nextRetryAtMs - now}ms），跳过"
                )
                continue
            }

            // 存进去的地址在采集时再认一次：库里可能留着收口规则之前的老地址，
            // 发一次注定失败的请求不如直接报"地址不合规"，让这一源在结论里显形
            val badAddress = com.redtv.tv.core.data.SourceSiteRules.addressRejectReason(site.apiUrl)
            if (badAddress != null) {
                RedLogger.w("CollectorService", "${site.name} 地址不合规，本轮跳过: ${com.redtv.tv.core.util.LogSafe.message(badAddress)}（地址 ${com.redtv.tv.core.util.LogSafe.url(site.apiUrl)}）")
                pending = null
                retryState.recordFailure(now, "bad_address")
                done += SiteOutcome(siteId = site.id, name = site.name, failures = listOf(SiteFailure.BadAddress(badAddress)))
                continue
            }

            val resumed = pending?.takeIf { it.siteId == site.id }
            val run = try {
                collectFromSite(site, resumed?.cursor, outOfBudget)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 让路等待中被取消：断点已在上一段落盘，这一段的账不结，下一段从原断点重来
            } catch (e: Exception) {
                RedLogger.e("CollectorService", "${site.name} 采集异常中断: ${com.redtv.tv.core.util.LogSafe.message(e.message)}", e)
                retryState.recordFailure(now, "exception")
                done += (resumed?.outcome ?: SiteOutcome(siteId = site.id, name = site.name))
                    .merge(SiteOutcome(siteId = site.id, name = site.name, failures = listOf(SiteFailure.Unreachable(failureReason(e)))))
                // 异常型退避到此为止：continue 跳过下面按 pausedCursor 的结算，
                // 同一次异常不再被记一次 "unreachable"（否则连续退避翻倍）
                continue
            }
            // 前半段的账带过来相加，否则跨段的源总账会少报（没续跑时前半段是空的，相加不影响）
            val outcome = (resumed?.outcome ?: SiteOutcome(siteId = site.id, name = site.name)).merge(run.outcome)

            // 采完（没带断点）记一次成功、清掉该源站的失败冷却；断点意味着预算用完不是失败
            if (run.pausedCursor == null) {
                if (outcome.failures.none { it is SiteFailure.Unreachable }) retryState.reset()
                else retryState.recordFailure(now, "unreachable")
            }

            val cursor = run.pausedCursor
            if (cursor != null) {
                pending = PendingSite(site.id, cursor, outcome)
                CollectScheduler.saveRound(context, RoundState(round.startedAt, done, pending))
                // 段是主动收的，不是跑完了：结论行和时间戳都不落，剩下的交给下一段。
                // 走 PerfLog 而不是 RedLogger.i：这是 release 设备轮唯一的"断点落在哪"锚点，
                // I 级会被 R8 剥掉（M8 真机轮就是因为这条看不见，只能靠 DB 判读）
                com.redtv.tv.core.util.PerfLog.i(
                    "CollectorService",
                    "${site.name} 用完本段预算（跑了 ${(android.os.SystemClock.elapsedRealtime() - segmentStartedAt) / 1000} 秒），" +
                        "断点记在 typeId=${cursor.typeId} 第 ${cursor.page} 页，剩下的由下一段续"
                )
                // KEEP 在 Worker 路径会被丢掉（同一工单还在跑），那边由 Worker 的 continuePausedRound
                // 用 REPLACE + 固定 60s 接力；这里只对首启空库的直调路径（DataInitializer）有效
                CollectScheduler.scheduleNextSegment(context)
                return CollectResult(
                    scanned = done.sumOf { it.scanned } + outcome.scanned,
                    newVideos = done.sumOf { it.newVideos } + outcome.newVideos,
                    duplicates = done.sumOf { it.duplicates } + outcome.duplicates,
                    newLines = done.sumOf { it.newLines } + outcome.newLines,
                    rejected = done.sumOf { it.rejected } + outcome.rejected,
                    blocked = blockedSoFar,
                    overQuota = overQuotaSoFar,
                    verdict = CollectOutcome.verdict(done + listOf(outcome)),
                    siteOutcomes = done + listOf(outcome),
                    pausedCursor = cursor
                )
            }

            pending = null
            done += outcome
            RedLogger.i(
                "CollectorService",
                "${site.name} 完成: 扫描${outcome.scanned}, 新增${outcome.newVideos}, " +
                    "重复${outcome.duplicates}, 线路${outcome.newLines}, 拒绝${outcome.rejected}"
            )
        }

        // 整轮跑到头了才结这笔账：断点再留着只会让下一轮接一段不存在的工作。
        // 但取消不算"跑到头"——账清了下一段就不知道从哪接
        clearRoundUnlessCancelled { CollectScheduler.clearRound(context) }

        // 结论行只在有问题时出现：全绿的轮次没必要每轮刷一句"没问题"
        CollectOutcome.summary(done)?.let { RedLogger.w("CollectorService", "本轮采集结果 → $it") }
        // 这一句是阶段二唯一的坏模型痕迹：出厂阈值下恒不出现，出现就说明闸在兜东西
        CollectOutcome.quotaNote(overQuotaSoFar)?.let { RedLogger.w("CollectorService", "本轮采集结果 → $it") }
        val verdict = CollectOutcome.verdict(done)
        // 同上：整轮结项只有这一行，走 PerfLog 才能进 release 的 logcat
        com.redtv.tv.core.util.PerfLog.i(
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
            blocked = blockedSoFar,
            overQuota = overQuotaSoFar,
            verdict = verdict,
            siteOutcomes = done
        )
    }

    companion object {
        private const val TAG = "CollectorService"
        const val ERR_IN_PROGRESS = "采集进行中"
        const val ERR_RECOVERY_BLOCKED = "片库待处置，暂停采集"

        /**
         * 拦停配额：真正的保险丝。模型文件坏成一屏误杀时，最多按段拦 200 条就自动恢复照收。
         * **口径是"每段"**——COL-10A 的分段续跑每段新建一个 CollectorService，blockedSoFar 跟着实例走。
         */
        const val BLOCK_QUOTA_PER_ROUND = 200

        /**
         * 入库判定（spec §6.2）：三态落库、拦停配额照旧。
         *
         * - 符合 / 待确认 → status=1 照收（待确认只是不进目录，仍是已入库条目，判重照常）；
         * - 不符合 → status=0 进拦停分区，本段计数 +1；
         * - 配额用满 → 照收，但**必须报 overQuota**：这是"模型坏了不会把片库长片能力清零"的保险丝，
         *   痕迹靠这条计数 + 日志，不许静默。
         */
        internal fun decideStatus(
            title: String,
            synopsis: String,
            mod1: Mod1Scorer?,
            legacy: FilterModel,
            blockedSoFar: Int,
            quota: Int = BLOCK_QUOTA_PER_ROUND
        ): GateOutcome {
            val verdict = FilterRouter.judge(title, synopsis, mod1, legacy)
            return when {
                verdict.status != 0 -> GateOutcome(
                    status = 1,
                    mod1State = verdict.state,
                    fit = verdict.fit,
                    blockedSoFar = blockedSoFar
                )
                blockedSoFar >= quota -> {
                    RedLogger.w(
                        "CollectorService",
                        "《$title》判不符合但拦停配额已用满（$quota），照收"
                    )
                    GateOutcome(
                        status = 1,
                        mod1State = FilterRouter.STATE_FIT,
                        fit = verdict.fit,
                        blockedSoFar = blockedSoFar,
                        overQuota = true
                    )
                }
                else -> GateOutcome(
                    status = 0,
                    mod1State = FilterRouter.STATE_REJECT,
                    fit = verdict.fit,
                    blockedSoFar = blockedSoFar + 1
                )
            }
        }

        /**
         * 失败原因要能被日志和结果安全携带：异常 message 常常整段是 URL（含 token/签名），
         * 所以 HTTP 类只留状态码，其余走截断。
         */
        internal fun failureReason(e: Throwable): String = when (e) {
            is CmsHttpException -> "HTTP ${e.code}"
            else -> com.redtv.tv.core.util.LogSafe.message(e.message)
        }
    }

    /**
     * 收尾清账前再确认一次取消：取消是协作式的，取消信号可能在上一个挂起点之后才到，
     * 此时清掉断点等于把"这一轮采到哪"从盘上抹掉，下一段只能从头采。
     */
    internal suspend fun clearRoundUnlessCancelled(clear: () -> Unit) {
        currentCoroutineContext().ensureActive()
        clear()
    }

    /**
     * 单个分类在页循环内的全部可变状态。
     * 抽出来的理由：原先 watermark/depthLimit/pageCount/bottomLaid/emptyPage/page
     * 六条 var 散落在分类循环体里，每次进新分类都要手工重置——
     * 封装成对象后，新建即重置，忘记重置的代价不再是"静默用上一类的旧值"。
     * 源级计数器（scanned/newVideos 等）跨分类累积，不属于这里。
     */
    internal class CategoryCrawlState(
        var watermark: Watermark,
        var depthLimit: Int = -1,
        var pageCount: Int = -1,
        var bottomLaid: Boolean = false,
        val emptyPage: EmptyPageConfirmer = EmptyPageConfirmer(),
        var page: Int = 1,
    )

    /** 一个源在本段里的产出：这段的账目 + 因预算用完而留下的断点（null 表示这个源采到头了） */
    internal data class SiteRun(val outcome: SiteOutcome, val pausedCursor: CollectCursor?)

    /**
     * 采一个源，从 [startCursor] 指的那一页接上（null 表示从头采），预算用完就带着断点回来。
     *
     * [outOfBudget] 只在页边界问一次：一页最多几秒，问得再稀也不会越过预算；
     * 反过来，贴着系统那道 600 秒才收手就等于把收尾时机交给系统的强杀。
     */
    internal suspend fun collectFromSite(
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
        var noItemTime = false
        var pausedCursor: CollectCursor? = null

        // ---- 入口阶段:拉分类、定断点、读水位线。纯输入处理,不碰任何采集计数器 ----
        val types = try {
            retryFetch("${site.name} 分类表") { fetcher.categories(site.apiUrl) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // 取消不是"这一源采不到"：吞掉后本段会照常走完并清掉断点账本
        } catch (e: Exception) {
            RedLogger.e("CollectorService", "${site.name} 分类表拉不到: ${failureReason(e)}")
            return SiteRun(SiteOutcome(siteId = site.id, name = site.name, failures = listOf(SiteFailure.Unreachable(failureReason(e)))), null)
        }
        RedLogger.d("CollectorService", "${site.name} 返回 ${types.size} 个分类")

        val typeIdsToFetch = CategoryScope.candidateTypes(types)
        RedLogger.d(
            "CollectorService",
            "${site.name} 候选分类 $typeIdsToFetch（" +
                typeIdsToFetch.joinToString(",") { id -> types.firstOrNull { it.id == id }?.name ?: "全站混排" } +
                "，该站共 ${types.size} 个分类）"
        )

        // 续跑：断点所在分类之前的分类已经算过账，从它起步。断点分类不在这一轮的分类表里
        // （源改了分类）就整个源从第 1 页重来——宁可重采一遍，也不能把没采的分类当成采过了
        var resumeIndex = typeIdsToFetch.indexOf(startCursor?.typeId ?: -1)
        if (startCursor != null && resumeIndex < 0) {
            RedLogger.i("CollectorService", "${site.name} 断点分类 typeId=${startCursor.typeId} 已不在分类表里，本源从第 1 页重采")
            resumeIndex = -1
        }

        // 水位线按 (源 × 分类) 存，一次读进内存：分类候选只有几个，逐条查不如一次拿全
        val cursors = db.sourceCursorDao().getAll().filter { it.siteId == site.id }.associateBy { it.typeId }

        segmentStop@ for ((typeIndex, typeId) in typeIdsToFetch.withIndex()) {
            if (typeIndex < resumeIndex) continue
            // 全站混排没有分类名（用空名自洽），真分类取分类表里的名字
            val categoryName = if (CategoryScope.isSiteFeed(typeId)) "" else types.firstOrNull { it.id == typeId }?.name.orEmpty()
            val stored = cursors[typeId]?.toWatermark()
            // 分类被源站改名挂到别的内容上了：旧水位线代表的是另一批片子，作废重铺
            val prev = stored?.takeUnless { Watermark.isStale(it, categoryName) }
            if (prev == null && stored != null) {
                RedLogger.i("CollectorService", "${site.name} typeId=$typeId 分类名已变（${stored.categoryName} → $categoryName），水位线作废重铺")
            }
            // 铺过底的老分类只做增量：翻到见过的那条时间就收。没铺过底的整类铺到接口深度
            val needDeepPass = prev == null || !prev.deepDone
            // 单个分类的采集状态收拢到一个显式小对象：原先 6 条散落 var 在 90 行循环体里互相咬合，
            // 读的时候得在脑内维护"这条 var 在哪个分支被改过"。收进一个对象后,
            // 状态的归属和生命周期一目了然,而且不会漏改某一条。
            val crawl = CategoryCrawlState(
                watermark = prev ?: Watermark(site.id, typeId, categoryName, 0L, deepDone = false),
                page = if (typeIndex == resumeIndex) startCursor?.page ?: 1 else 1
            )
            while (true) {
                val response = try {
                    retryFetch("${site.name} typeId=$typeId page=${crawl.page}") { fetcher.list(site.apiUrl, typeId, crawl.page) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e // 同上：一页被取消不等于"这一截内容缺了"
                } catch (e: Exception) {
                    RedLogger.e("CollectorService", "${site.name} typeId=$typeId page=${crawl.page} 请求失败: ${failureReason(e)}")
                    // 一页拿不到就放弃这个分类剩下的所有页：这一截内容是缺的，得跟着结果报出去
                    failures += SiteFailure.Interrupted(typeId, crawl.page, failureReason(e))
                    break
                }

                // 深度只在第一页定一次：pagecount 是接口自报的，族分类照它铺（封顶硬保险），
                // 全站混排维持 200 页。自报 0 页的分类不再要第二页
                if (crawl.depthLimit < 0) {
                    crawl.depthLimit = PageWindow.pageLimit(typeId, response.pageCount)
                    crawl.pageCount = response.pageCount
                    if (response.pageCount < 0) pageCountUnknown = true
                    if (needDeepPass) {
                        RedLogger.i(
                            "CollectorService",
                            "${site.name} typeId=$typeId「$categoryName」铺底层：本轮最多 ${crawl.depthLimit} 页（源报共 ${crawl.pageCount} 页）"
                        )
                    }
                }

                if (response.items.isEmpty()) {
                    // 空页通常即到头：接口报的深度可能虚高（实测有站自报 2089 页、300 页后就是空的）。
                    // 但单次空响应也可能是限流/瞬断，判底会把 deepDone 落成 true、这一分类永久转增量，
                    // 所以先同页复核一次，连续两次空页才认底
                    if (crawl.emptyPage.onEmptyPage()) {
                        crawl.bottomLaid = true
                        break
                    }
                    RedLogger.i("CollectorService", "${site.name} typeId=$typeId page=${crawl.page} 返回空页，复核同一页")
                    delay(if (PlaybackGate.watching) policy.emptyPageRecheckWatchingMs else policy.emptyPageRecheckDelayMs)
                    continue
                }
                crawl.emptyPage.onItems()
                scanned += response.items.size

                for (item in response.items) {
                    val r = ingestItem(item, site, scanned)
                    if (r.rejected) rejected++
                    if (r.duplicate) duplicates++
                    if (r.newVideo) newVideos++
                    if (r.linesAdded > 0) newLines += r.linesAdded
                }

                val decision = Watermark.decide(response.items.map { it.updatedAt }, crawl.watermark.newestSeenMs)
                if (decision.timeUnknown) noItemTime = true
                // 本页处理完才抬高水位线：这一页的新条目已经进过库（按条幂等），抬到本页最新时间
                crawl.watermark = Watermark.advance(decision, crawl.watermark)
                // 抬不起来（源不给条目时间）就判不了新内容：这类不按接口深度铺，回落到头部窗口
                if (crawl.watermark.newestSeenMs == 0L && crawl.depthLimit > PageWindow.SITE_FEED_PAGES) {
                    crawl.depthLimit = PageWindow.headWindow(typeId, crawl.pageCount)
                    RedLogger.i(
                        "CollectorService",
                        "${site.name} typeId=$typeId「$categoryName」条目不带时间，水位线判不了新内容：窗口收回到 ${crawl.depthLimit} 页，不按源报的深度铺"
                    )
                }

                crawl.page++
                if (PlaybackGate.watching) delay(policy.pageIntervalWatchingMs) else if (crawl.page % policy.pageIntervalEveryNPages == 0) delay(policy.pageIntervalDelayMs)

                if (crawl.page > crawl.depthLimit) {
                    crawl.bottomLaid = true
                    // 收闸不能悄悄走：还有后续页没拿就是缺了一截，得跟着结果报出去
                    if (stoppedAtPage == null && PageWindow.hitCap(typeId, crawl.page - 1, crawl.pageCount)) {
                        RedLogger.w(
                            "CollectorService",
                            "${site.name} typeId=$typeId 第 ${crawl.page - 1} 页收闸（本轮上限 ${crawl.depthLimit} 页，源报共 ${crawl.pageCount} 页），剩下的没采"
                        )
                        stoppedAtPage = crawl.page - 1
                    }
                    break
                }
                if (!needDeepPass && decision.stop) {
                    // 增量档：翻到水位线以下说明这一类没有新内容了，再往下全是老账
                    crawl.bottomLaid = true
                    break
                }
                // 预算只在这一处问：还有下一页要跑却已经到线，就带着断点收段，剩下的留给下一段
                if (outOfBudget()) {
                    // 收段这一档的水位线不落库：这一截还没定局，落早了下一段会把没采过的页当成采过
                    pausedCursor = CollectCursor(site.id, typeId, crawl.page)
                    break@segmentStop
                }
            }

            if (crawl.bottomLaid) {
                finishCategory(site, typeId, categoryName, crawl.watermark, needDeepPass)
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
                pageCountUnknown = pageCountUnknown,
                noItemTime = noItemTime
            ),
            pausedCursor
        )
    }

    /** 分类收尾:铺到底后写回 deepDone=true 的水位线并打日志。抽自 collectFromSite 主干——
     *  只读入参、写 db + 日志,不碰采集计数器,迭代为纯副作用,可独立验证。db 写是 suspend,故本方法带 suspend。 */
    private suspend fun finishCategory(
        site: SourceSiteEntity,
        typeId: Int,
        categoryName: String,
        watermark: Watermark,
        needDeepPass: Boolean
    ) {
        // deepDone 强制置真:走到这里就是"这一类本轮铺到了本轮打算铺的最深处",
        // 下一轮只做增量。中途收段/请求失败都不会到这里
        db.sourceCursorDao().upsert(watermark.copy(deepDone = true).toCursorEntity())
        val shown = if (watermark.newestSeenMs > 0L)
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
                .format(java.util.Date(watermark.newestSeenMs))
        else "无(源不给条目时间)"
        // 日志措辞按这一趟干了什么分开:增量轮每轮都到这里,写"铺到底"会让人以为底层还在重铺
        val stage = if (needDeepPass) "铺到底,转增量档" else "增量到头"
        RedLogger.i("CollectorService", "${site.name} typeId=$typeId「$categoryName」$stage;水位线 $shown")
    }

    /**
     * 单条输入的入库决策:采样→分类→判重/拒收链→(新条目)→模型 gate→入库+线路。
     * 抽自 collectFromSite 主干。成员 [blockedSoFar]/[overQuotaSoFar] 在方法内逐条递进——
     * 原循环里每条 item 结束（含拒收分支）后即更新计数,行为从外部看不可区分;
     * 采集计数器 rejected/duplicates/newVideos 经 [IngestOutcome] 回传后由调用方累加,
     * 取值不与原"逐条在循环内累加"的顺序冲突。
     */
    private suspend fun ingestItem(item: CmsVideoItem, site: SourceSiteEntity, scanned: Int): IngestOutcome {
        // 采样日志:每源前 N 个视频打印 playUrl 状态。地址只留主机,播放地址带鉴权参数
        if (scanned <= policy.sampleLogCount) {
            RedLogger.d(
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

        if (category == null) return IngestOutcome(rejected = true)

        val dedupKey = VideoNormalizer.dedupKey(item.name, item.year)
        val episodeCount = maxEpisodeCount(item)
        val existing = db.videoDao().findByDedupKey(dedupKey)
            ?: db.videoDao().findDuplicate(
                item.name, VideoNormalizer.cleanYear(item.year), item.area, category, item.desc
            )

        if (existing != null) {
            if (existing.deleted == 1) {
                RedLogger.d(TAG, "视频 ${item.name} 已被清退，拒绝入库")
                return IngestOutcome(rejected = true)
            }
            val linesAdded = insertPlayLines(existing.id, site.id, item)
            return IngestOutcome(duplicate = true, linesAdded = linesAdded)
        }

        if (db.videoDao().rejectsMovieForm(item.name, episodeCount)) {
            RedLogger.d(TAG, "《${item.name}》剧集形态已在库，拒收电影形态")
            return IngestOutcome(rejected = true)
        }
        if (rejectsSingleEpisode(VideoNormalizer.cleanYear(item.year), episodeCount)) {
            RedLogger.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 只有一集，不是电视剧，拒收")
            return IngestOutcome(rejected = true)
        }
        if (SynopsisGate.rejectsBlankSynopsis(item.desc)) {
            RedLogger.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 简介为空，拒收")
            return IngestOutcome(rejected = true)
        }
        if (SynopsisGate.rejects(context, item.name, item.desc)) {
            RedLogger.i(TAG, "《${item.name}》简介与片单同名条目零重合，判同名异物拒收")
            return IngestOutcome(rejected = true)
        }
        if (!hasPlayableLine(item)) {
            RedLogger.i("CollectorService", "《${item.name}》(${item.year.ifBlank { "-" }}) 没有任何可用播放地址，不入库")
            return IngestOutcome(rejected = true)
        }

        // 新模型说了算：三态随 status 一起落库（旧 n-gram 通道永不拦停）。
        // 简介必须一起给：这一版模型的判据以简介为主（`item.desc` 可为 null，
        // 所以 orEmpty 兜一下——空简介自动退回题名通道）
        val gate = decideStatus(
            item.name,
            item.desc.orEmpty(),
            FilterModelSource.mod1(context),
            FilterModelSource.model(context),
            blockedSoFar
        )
        val status = gate.status
        blockedSoFar = gate.blockedSoFar
        if (gate.overQuota) overQuotaSoFar++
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
                status = status,
                mod1State = gate.mod1State,
            )
        )

        if (videoId <= 0) return IngestOutcome()

        if (status == 0) {
            RedLogger.i(
                "CollectorService",
                "《${item.name}》(${item.year.ifBlank { "-" }}) 模型判不符合（符合度 ${"%.3f".format(gate.fit)}），拦停待审（本段第 $blockedSoFar 条）"
            )
            // 拦停行照常留线路：放行才立刻能播（T8 实测过的前提，不是可选项）
            val linesAdded = insertPlayLines(videoId, site.id, item)
            return IngestOutcome(linesAdded = linesAdded)
        }
        val linesAdded = insertPlayLines(videoId, site.id, item)
        return IngestOutcome(newVideo = true, linesAdded = linesAdded)
    }

    /** 单条输入的入库结果：三个采集计数（rejected/duplicates/newVideos）+新增线路数 */
    private data class IngestOutcome(
        val rejected: Boolean = false,
        val duplicate: Boolean = false,
        val newVideo: Boolean = false,
        val linesAdded: Int = 0,
    )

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
                RedLogger.w("CollectorService", "$what 第 $attempt 次尝试（共 ${PageWindow.ATTEMPTS} 次）")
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

    // L4 阶段 D：app 的仪器测试直接调用，跨模块后升 public
    suspend fun insertPlayLines(videoId: Long, siteId: Long, item: CmsVideoItem): Int {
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
                            weight = census.weightFor(ep.url)
                        )
                    )
                    if (inserted > 0) count++
                }
            }
        }
        RedLogger.d(TAG, "视频 ${item.name} 插入 $count 条线路 (${lines.size} 个线路)")
        return count
    }

    /**
     * 新建前必须至少有一条能解析出地址的线路。
     *
     * 空白/不可解析的播放串算出 0 集，而形态闸门只拦"恰好 1 集"，0 集会直接穿到 insert，
     * 在片库里留下一张点开就报错的空壳封面。只看新建分支：已有条目的补线路路径不受影响。
     */
    internal fun hasPlayableLine(item: CmsVideoItem): Boolean =
        splitPlayUrlBlocks(item.playUrl).any { parseEpisodes(it).isNotEmpty() }

    /** 形态判定用：该条目最长的一条线路有几集（<=1 即电影形态）。
     *  火狐系整块打包线按集名跨度读，"第1-20集…第61-80集完结"是 80 集不是 4 行 */
    internal fun maxEpisodeCount(item: CmsVideoItem): Int =
        splitPlayUrlBlocks(item.playUrl).maxOfOrNull {
            EpisodeNaming.blockEpisodeCount(parseEpisodes(it).map { ep -> ep.name })
        } ?: 0

    private data class EpisodeEntry(val name: String, val url: String)

    private data class SiteRetryState(
        var consecutiveFailures: Int = 0,
        var nextRetryAtMs: Long = 0L,
        var lastFailureType: String? = null,
        private val backoffBaseMs: Long,
        private val backoffMaxMs: Long,
    ) {
        fun recordFailure(now: Long, failureType: String) {
            consecutiveFailures += 1
            lastFailureType = failureType
            val backoffMs = minOf(backoffBaseMs * consecutiveFailures, backoffMaxMs)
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
    /**
     * 模型拦停待审条数（旧 n-gram 通道恒为 0；新模型就位后可能 >0）。**口径只有"这一段"**：分段续跑每段新建一个 CollectorService、
     * 计数跟着实例走，跨段不结转——不像同栏 scanned/newVideos 那样是 done.sumOf 出来的轮次总账。
     * 要看拦停的真实总数查库（countBlockedRows），这个数只供日志与 WorkData 参考。
     * 顺带一句：拦停行的线路照常写入，所以 newLines 是"写入的线路数"，不是"可播的线路数"。
     */
    val blocked: Int = 0,
    /**
     * 本段"命中不符合但拦停配额已用满、于是照收入库"的条数（旧 n-gram 通道恒为 0；新模型就位后可能 >0）。
     * 与 [blocked] 同为每段口径、跨段不结转。这一格是阶段二唯一的坏模型痕迹：
     * 配额之后的命中条目进了片库不留行级标记，只有这个数能说"闸确实在兜东西"。
     */
    val overQuota: Int = 0,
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

/**
 * 入库状态判定的结果：写库的 status、三态、符合度、推进后的拦停计数、以及"配额用满后照收"这一格标记。
 * 几样一起返回是因为配额同时影响状态与计数——命中了但不拦，又不能把这算成一次正常照收。
 */
data class GateOutcome(
    val status: Int,
    /** 1 符合 / 2 待确认 / 0 不符合；随 status 一起写进 tb_video.mod1_state */
    val mod1State: Int = FilterRouter.STATE_FIT,
    /** 符合度；[FilterModel.UNSCORED]＝没算（旧通道空模型） */
    val fit: Double = FilterModel.UNSCORED,
    val blockedSoFar: Int,
    val overQuota: Boolean = false
)
