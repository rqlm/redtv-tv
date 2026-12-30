package com.redtv.tv.core.data

import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.data.local.ReviewRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 复查一页最多列这么多条：遥控器整页滚着看，再多就不是给人逐条判的了 */
private const val REVIEW_PAGE_LIMIT = 100

/** 清退/游标推进都打这一行，装机取证时一眼对上 */
private const val REVIEW_TAG = "Review"

/**
 * 采后复查（P2-1 拆分）：复查游标、待查计数、复查队列、逐条清退、游标推进、拦停分区。
 */
internal class ReviewRepository(context: android.content.Context) : RepositorySupport(context) {

    /**
     * 上次复查的游标。从没复查过时用**首次安装时刻**：预置片库那 876 部的 create_time 是打包机上
     * 采集的时间，必然早于装机时刻，所以这条基线天然把自带片挡在门外，只露出设备自己采回来的。
     */
    suspend fun reviewSinceMs(): Long = withContext(Dispatchers.IO) { reviewPosition().timeMs }

    private fun reviewPosition(): ReviewPosition = ReviewCursor.read(prefs, ::installTimeMs)

    private fun installTimeMs(): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
    }.getOrDefault(0L)

    /**
     * 设置页那一行报的「待查几部」：与复查列队**同一段谓词**。
     *
     * 判据在采集入库时就写进 `mod1_state` 了，这里只需一条 COUNT：不再逐条跑模型（1000 行 ONNX
     * 推理会让设置页卡二十秒），也不再查豆瓣证据——那些证据只用来给人标红，不进入选条件。
     */
    suspend fun countReviewPending(): Result<Int> = ioResult("countReviewPending") {
        val since = reviewPosition()
        db.videoDao().countReviewDoubtRows(since.timeMs, since.videoId)
    }

    /**
     * 一页复查队列（最早在前）。
     *
     * 入选判据已经在 SQL 里（只取 `mod1_state = 2`），所以这里只剩两件事：
     * 1. 用 [ReviewWindow.pick] 定这一页与游标；
     * 2. **只对页内展示行**跑一次路由（推理 10–30ms/条，整页之外的行不该为展示付费）。
     *
     * 模型没就位时原样保留库内三态：拿旧通道重算会把待确认（2）覆盖成符合（1），
     * 队列就会凭空少一条——`modelMissing` 这时只影响页头那句解释文字。
     */
    suspend fun getReviewQueue(limit: Int = REVIEW_PAGE_LIMIT): Result<ReviewQueueDto> =
        ioResult("getReviewQueue") {
            val since = reviewPosition()
            val mod1 = SpiderPorts.filterModels.mod1(context)
            val modelMissing = mod1 == null
            val rows = db.videoDao().getReviewRows(since.timeMs, since.videoId, ReviewWindow.queryLimit(limit))
                .map { it.toReviewDto() }
            val picked = ReviewWindow.pick(rows, pageLimit = limit)
            val legacy = SpiderPorts.filterModels.model(context)
            val items = if (mod1 == null) picked.items else picked.items.map { dto ->
                dto.withVerdict(FilterRouter.judge(dto.title, dto.synopsis, mod1, legacy))
            }
            ReviewQueueDto(
                items = items,
                since = since,
                truncated = picked.truncated,
                scannedUntil = picked.scannedUntil,
                modelMissing = modelMissing
            )
        }

    /**
     * 逐条清退：与开机迁移同一套墓碑口径（deleted=1 且 status=0、线路同一时间戳跟着软删、
     * 观看痕迹一起清，见 HIST-2）。dedup_key 留在墓碑行上，采集端命中即永久拒收，所以退掉不会再被采回来。
     *
     * 一次只退用户按了确定的那一条。批量默认勾选不做——删除类操作的守卫要用户原话。
     */
    suspend fun purgeReviewed(item: ReviewItemDto): Result<Int> = ioResult("purgeReviewed") {
        val videoId = item.videoId
        val now = System.currentTimeMillis()
        var linesDropped = 0
        db.withTransaction {
            val changed = db.videoDao().markReviewedTombstone(videoId, item.title, item.year, item.collectedAt, now)
            check(changed == 1) { "待查影片已变化" }
            linesDropped = db.playLineDao().softDeleteAllForVideo(videoId, now)
            // 显示后若新增了进度，整笔回滚，让用户重新核对。
            check(db.progressDao().deleteForReviewedVideo(videoId) == item.progressCount) { "观看进度数量已变化" }
        }
        Log.i(REVIEW_TAG, "复查清退 videoId=$videoId，线路 -$linesDropped")
        linesDropped
    }

    /**
     * 「本次复查已完成」：把游标写到调用方算好的 [mark]。
     */
    suspend fun markReviewDone(mark: ReviewPosition): Result<Unit> = ioResult("markReviewDone") {
        ReviewCursor.write(prefs, mark)
        Log.i(REVIEW_TAG, "复查游标推到 $mark")
        Unit
    }

    /** 多取一行判断是否还有更早的记录。总量和本页来自同一个数据库快照。 */
    suspend fun getBlockedPage(
        limit: Int = BLOCKED_PAGE_LIMIT,
        before: ReviewPosition? = null
    ): Result<BlockedPageDto> = ioResult("getBlockedPage") {
        require(limit in 1 until Int.MAX_VALUE)
        db.withTransaction {
            val rows = db.videoDao().getBlockedRows(limit + 1, before?.timeMs, before?.videoId ?: 0L)
            BlockedPageDto(
                items = rows.take(limit).map {
                    BlockedItemDto(
                        videoId = it.id, title = it.title, year = it.year.orEmpty(),
                        lineCount = it.lineCount, collectedAt = it.createTime,
                        sourceName = it.sourceName.orEmpty(), category = it.category.orEmpty(),
                        synopsis = it.synopsis.orEmpty()
                    )
                },
                total = db.videoDao().countBlockedRows(),
                hasMore = rows.size > limit
            )
        }
    }

    /**
     * 放行：**不做二次确认**，与"清退"恰好相反。
     */
    suspend fun releaseBlocked(videoId: Long): Result<Boolean> = ioResult("releaseBlocked") {
        val changed = db.videoDao().releaseBlocked(videoId)
        Log.i(REVIEW_TAG, "放行 videoId=$videoId 影响 $changed 行")
        changed > 0
    }

    private fun ReviewRow.toReviewDto(): ReviewItemDto = ReviewItemDto(
        videoId = id,
        title = title,
        year = year.orEmpty(),
        synopsis = synopsis.orEmpty(),
        category = category.orEmpty(),
        sourceName = sourceName.orEmpty(),
        lineCount = lineCount,
        episodeCount = episodeCount,
        collectedAt = createTime,
        doubanListed = SpiderPorts.doubanList.listed(context, title, year),
        synopsisListed = SpiderPorts.synopsis.listed(context, title),
        mod1State = mod1State,
        progressCount = progressCount
    )

    companion object {
        /** 拦停分区一页最多列这么多条：与复查页同族，再多就不是给人逐条点的了 */
        private const val BLOCKED_PAGE_LIMIT = 50
    }
}
