package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.common.SpiderWriteGate
import com.redtv.tv.core.common.VideoNormalizer
import com.redtv.tv.core.common.rejectsSingleEpisode
import com.redtv.tv.core.data.local.VideoEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * 片单驱动回填：按 assets 下两份豆瓣验收片单（2800791 主片单 + 108592425 高分战争/谍战片单，按标题去重合并）
 * 逐条在活跃 CMS 源搜索，命中即 forcedCategory 入库。
 *
 * 片单本身即白名单，标题级 classify 仅用于挑选分类，不作为收录门槛；
 * 黑名单仍生效（防同名境外/娱乐条目误入），与片单冲突的 8 条由用户裁决暂缓，硬跳过；
 * 新建条目还要过 SynopsisGate——按片名搜索最易撞同名异物，简介与片单零重合即拒收。
 *
 * WorkManager 单次执行有 10 分钟上限，故按时间预算分批：
 * 每批约 8 分钟，进度游标存 SharedPreferences，跑完自动续排下一批。
 */
class TargetBackfillService(private val context: Context) {

    private val db by lazy { AppDatabase.getDatabase(context) }
    private val fetcher = CmsFetcher()
    private val collector = CollectorService(context)

    data class TargetEntry(val title: String, val doubanType: String)

    data class BackfillStats(
        var processed: Int = 0,
        var coveredBefore: Int = 0,
        var matchedTitles: Int = 0,
        var newVideos: Int = 0,
        var newLines: Int = 0,
        var blacklistedHits: Int = 0,
        var synopsisRejected: Int = 0,
        var notFound: Int = 0
    )

    suspend fun runBatch(timeBudgetMs: Long = 8 * 60 * 1000): BackfillBatchResult =
        withContext(Dispatchers.IO) {
            // 每批一个新的运行号：只有最新那次才允许落盘游标（见 finally）
            val runId = activeRun.incrementAndGet()
            if (!SpiderWriteGate.tryEnter()) {
                Log.i(TAG, "写闸被采集占用，本批让路，稍后重试")
                return@withContext BackfillBatchResult(done = false, deferred = true)
            }
            try {
                runBatchLocked(timeBudgetMs, runId)
            } finally {
                SpiderWriteGate.leave()
            }
        }

    private suspend fun runBatchLocked(timeBudgetMs: Long, runId: Long): BackfillBatchResult {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val targets = loadTargets()
        if (targets.isEmpty()) {
            Log.e(TAG, "片单为空，回填中止")
            return BackfillBatchResult(done = true)
        }
        val allSites = db.sourceSiteDao().getAllActive()
        // 地址不合规的源（老版本存下来的 http 明文、或写坏的地址）不参与回填：
        // 一条片目标要遍历所有源，留着它每条都白跑一次，还把它算进覆盖率分母
        val sites = allSites.filter { site ->
            val reason = com.redtv.tv.core.data.SourceSiteRules.addressRejectReason(site.apiUrl)
            if (reason != null) {
                Log.w(TAG, "${site.name} 地址不合规，回填跳过: $reason")
                false
            } else true
        }
        if (sites.isEmpty()) {
            Log.e(TAG, "无可用采集源，回填中止")
            return BackfillBatchResult(done = true)
        }

        var cursor = prefs.getInt(KEY_CURSOR, 0)
        if (cursor >= targets.size) {
            Log.i(TAG, "游标 ${cursor} 已到片单末尾（${targets.size} 条），无需回填")
            return BackfillBatchResult(done = true)
        }

        // 库内已有标题（归一化后），用于幂等跳过
        val knownTitles = db.videoDao().getAllDedupKeys()
            .map { it.substringBefore('|') }
            .toHashSet()

        val stats = BackfillStats()
        val deadline = System.currentTimeMillis() + timeBudgetMs
        var idx = cursor

        // 游标必须落在 finally：被取消/异常中止的这批也已经入了库，不存盘就等于白跑，下批还会从头重搜
        try {
            while (idx < targets.size) {
                val t = targets[idx]
                idx++
                val norm = VideoNormalizer.normTitle(t.title)
                if (norm.isEmpty()) continue
                if (norm in knownTitles) {
                    stats.coveredBefore++
                    continue
                }

                val found = try {
                    ingestOne(t, norm, sites, stats)
                } catch (e: CancellationException) {
                    throw e // 工单被取消：立刻收手，别当"这一条回填失败"继续跑满 8 分钟预算
                } catch (e: Exception) {
                    Log.w(TAG, "《${t.title}》回填异常: ${e.message}")
                    false
                }
                stats.processed++
                if (found) {
                    stats.matchedTitles++
                    knownTitles.add(norm)
                } else {
                    stats.notFound++
                }

                if (System.currentTimeMillis() > deadline) break
            }
        } finally {
            if (runId == activeRun.get()) {
                prefs.edit().putInt(KEY_CURSOR, if (idx >= targets.size) targets.size else idx).apply()
            } else {
                Log.w(TAG, "跳过游标落盘：本批(runId=$runId)已被更新的回填运行取代，写下去会盖掉它的进度")
            }
        }

        val done = idx >= targets.size

        Log.i(
            TAG,
            "本批完成: 处理${stats.processed}, 命中${stats.matchedTitles}" +
                "(新视频${stats.newVideos}, 新线路${stats.newLines}, 黑名单拦截${stats.blacklistedHits}, " +
                "同名异物拒收${stats.synopsisRejected}), " +
                "未命中${stats.notFound}, 此前已覆盖${stats.coveredBefore}; " +
                "游标 $idx/${targets.size}${if (done) " [全部完成]" else ""}"
        )
        return BackfillBatchResult(done = done, cursor = idx, total = targets.size, stats = stats)
    }

    /** 单个片目标题：在各源搜索并入库所有同名命中。返回是否命中 */
    private suspend fun ingestOne(
        t: TargetEntry,
        norm: String,
        sites: List<SourceSiteEntity>,
        stats: BackfillStats
    ): Boolean {
        var foundAny = false
        for (site in sites) {
            val items = try {
                fetcher.search(site.apiUrl, t.title)
            } catch (e: Exception) {
                Log.d(TAG, "${site.name} 搜索《${t.title}》失败: ${e.message}")
                emptyList()
            }
            for (item in items) {
                if (VideoNormalizer.normTitle(item.name) != norm) continue
                if (VideoNormalizer.isBlacklisted(item.name)) {
                    stats.blacklistedHits++
                    continue
                }
                if (VideoNormalizer.isForeignArea(item.area)) continue
                foundAny = true
                ingestItem(site, item, t, stats)
            }
            delay(150)
        }
        return foundAny
    }

    private suspend fun ingestItem(
        site: SourceSiteEntity,
        item: CmsVideoItem,
        t: TargetEntry,
        stats: BackfillStats
    ) {
        val category = VideoNormalizer.classify(item.name, item.typeName, item.area, item.desc)
            ?: fallbackCategory(t.doubanType)
        val dedupKey = VideoNormalizer.dedupKey(item.name, item.year)
        val existing = db.videoDao().findByDedupKey(dedupKey)
            ?: db.videoDao().findDuplicate(
                item.name, VideoNormalizer.cleanYear(item.year), item.area, category, item.desc
            )
        if (existing != null) {
            // 墓碑行（deleted=1）= 人工清退过的剧，即使在片单里也不再复活
            if (existing.deleted == 1) {
                Log.d(TAG, "《${item.name}》已被清退，跳过")
                return
            }
            stats.newLines += collector.insertPlayLines(existing.id, site.id, item)
            return
        }
        // 片单里同名既有电影版也有剧集版：库里已是剧集形态时，电影版不再入新行
        val episodeCount = collector.maxEpisodeCount(item)
        if (db.videoDao().rejectsMovieForm(item.name, episodeCount)) {
            Log.d(TAG, "《${item.name}》剧集形态已在库，跳过电影形态命中")
            return
        }
        // 用户口径"我要的是电视剧，只有一集的肯定不是"：只看形态，不要求库里先有同名剧集
        if (rejectsSingleEpisode(VideoNormalizer.cleanYear(item.year), episodeCount)) {
            Log.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 只有一集，不是电视剧，跳过")
            return
        }
        // 用户原话"简介为空直接不要"：占位文案什么都证明不了，也正好堵住"空简介绕过三项两同"的洞
        if (SynopsisGate.rejectsBlankSynopsis(item.desc)) {
            stats.synopsisRejected++
            Log.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 简介为空，拒收")
            return
        }
        // 按片名搜索最容易撞上同名异物（搜"灵与肉"带回 1992 台湾片），简介与片单零重合即拒收
        if (SynopsisGate.rejects(context, item.name, item.desc)) {
            stats.synopsisRejected++
            Log.i(TAG, "《${item.name}》(${item.year.ifBlank { "-" }}) 简介与片单同名条目零重合，判同名异物拒收")
            return
        }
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
            stats.newVideos++
            stats.newLines += collector.insertPlayLines(videoId, site.id, item)
            Log.d(TAG, "回填入库《${item.name}》(${item.year.ifBlank { "-" }}) -> $category @ ${site.name}")
        } else {
            // 并发下 dedup_key 撞唯一索引：按已存在处理，补线路（墓碑行除外）
            db.videoDao().findByDedupKey(dedupKey)?.takeIf { it.deleted == 0 }?.let {
                stats.newLines += collector.insertPlayLines(it.id, site.id, item)
            }
        }
    }

    private fun fallbackCategory(doubanType: String): String {
        val type = VideoNormalizer.normTitle(doubanType)
        return if (type.contains("战争") || type.contains("历史")) "抗战" else "革命历史"
    }

    private suspend fun loadTargets(): List<TargetEntry> = withContext(Dispatchers.IO) {
        val seen = HashSet<String>()
        val out = mutableListOf<TargetEntry>()
        for (asset in ASSETS) {
            try {
                context.assets.open(asset).bufferedReader().useLines { lines ->
                    lines.drop(1) // 表头
                        .map { parseCsvRow(it) }
                        .filter { it.size >= 6 && it[0].isNotBlank() && it[0] !in DEFERRED }
                        .forEach { if (seen.add(it[0])) out.add(TargetEntry(it[0], it[5])) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "读取片单资产失败($asset): ${e.message}")
            }
        }
        out
    }

    /** 极简 CSV 行解析见 DoubanDoulist.parseRow：片单两份 asset 的读法只留一处 */
    private fun parseCsvRow(line: String): List<String> = DoubanDoulist.parseRow(line)

    data class BackfillBatchResult(
        val done: Boolean,
        val cursor: Int = 0,
        val total: Int = 0,
        val stats: BackfillStats = BackfillStats(),
        /** 写闸被采集占走，本批一片没动：按重试处理，不要续排下一批以免空转叠链 */
        val deferred: Boolean = false
    )

    companion object {
        private const val TAG = "TargetBackfill"
        private val ASSETS = listOf(
            "douban_doulist_2800791.csv",
            "douban_doulist_108592425.csv"
        )
        private const val PREFS = "backfill_state"
        private const val KEY_CURSOR = "cursor"

        /** 最近一次回填批次的运行号，用于让被取代的旧批次闭嘴（见 runBatch） */
        private val activeRun = AtomicLong(0)

        /**
         * 用户裁决"先做主体、冲突条后议"而暂缓的 7 条（与 TITLE_BLACKLIST 冲突）。
         * 《闯关东2》2026-10-11 随"连坐 5 部放行"出表：母名已收成 ^闯关东$，它不再撞黑名单
         */
        private val DEFERRED = setOf(
            "昙花梦", "大内群英", "霍东阁", "恶灵之门",
            "精武英雄陈真", "精武陈真", "陈真后传"
        )

        fun resetCursor(context: Context) {
            // 号一翻，正在收尾的旧批次就不再落盘，否则它把游标写回去、重置白做
            activeRun.incrementAndGet()
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_CURSOR).apply()
        }
    }
}
