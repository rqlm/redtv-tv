package com.redtv.tv.core.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 卡片还在、详情已下架（后台清退与首页渲染并发时才会撞上）：
 * 墓碑是永久的，"重新加载"不可能成功，必须和真正的读库失败区分开，否则用户只会反复按重试。
 */
class VideoGoneException(val videoId: Long) : Exception("视频已下架: $videoId")

/**
 * 本地片库的统一入口（P2-1 拆分后的 facade）。
 *
 * 内部按域拆为 [HomeRepository] / [DetailRepository] / [SpeedRepository] / [ReviewRepository] /
 * [PlayRepository] / [ProgressRepository] / [SettingsRepository] / [SearchRepository]，本类只做委托，
 * **公共方法签名逐字不变**，调用点（ViewModel / 迁移 / 采集）无需改动。
 */
class LocalRepository(
    context: Context,
) {
    private val home = HomeRepository(context)
    private val search = SearchRepository(context)
    private val detail = DetailRepository(context)
    private val speed = SpeedRepository(context)
    private val review = ReviewRepository(context)
    private val play = PlayRepository(context)
    private val progress = ProgressRepository(context)
    private val settings = SettingsRepository(context)

    /** 检查数据库是否已初始化（有视频数据） */
    suspend fun isInitialized(): Boolean = home.isInitialized()

    // ---- 首页一屏数据 ----
    suspend fun getHomeScreen(): Result<HomeScreenDto> = home.getHomeScreen()
    suspend fun catalogCards(ids: List<Long>): List<VideoBriefDto> = home.catalogCards(ids)

    // ---- 本地片名搜索 ----
    suspend fun searchVideos(query: String): Result<SearchPageDto> = search.searchVideos(query)

    // ---- 详情数据 ----
    suspend fun getDetail(videoId: Long): Result<VideoDetailDto> = detail.getDetail(videoId)
    suspend fun getTitle(videoId: Long): String? = detail.getTitle(videoId)
    suspend fun getResumePoint(videoId: Long): Result<WatchResumeDto?> = detail.getResumePoint(videoId)

    // ---- 线路测速选优 ----
    suspend fun shouldSpeedTest(videoId: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        speed.shouldSpeedTest(videoId, nowMs)
    suspend fun getLineCandidates(videoId: Long): Result<List<LineCandidateDto>> = speed.getLineCandidates(videoId)
    suspend fun applySpeedResult(videoId: Long, weights: Map<String, Int>, testedAtMs: Long): Result<Unit> =
        speed.applySpeedResult(videoId, weights, testedAtMs)

    // ---- 采后复查 ----
    suspend fun reviewSinceMs(): Long = review.reviewSinceMs()
    suspend fun countReviewPending(): Result<Int> = review.countReviewPending()
    suspend fun getReviewQueue(limit: Int = REVIEW_PAGE_LIMIT): Result<ReviewQueueDto> = review.getReviewQueue(limit)
    suspend fun purgeReviewed(item: ReviewItemDto): Result<Int> = review.purgeReviewed(item)
    suspend fun markReviewDone(mark: ReviewPosition): Result<Unit> = review.markReviewDone(mark)
    suspend fun getBlockedPage(
        limit: Int = BLOCKED_PAGE_LIMIT,
        before: ReviewPosition? = null
    ): Result<BlockedPageDto> = review.getBlockedPage(limit, before)
    suspend fun releaseBlocked(videoId: Long): Result<Boolean> = review.releaseBlocked(videoId)

    // ---- 播放请求 ----
    suspend fun requestPlay(videoId: Long, episodeIndex: Int, lineKey: String?): Result<PlayUrlInfo> =
        play.requestPlay(videoId, episodeIndex, lineKey)

    // ---- 进度上报 ----
    suspend fun reportProgress(
        videoId: Long,
        episodeIndex: Int,
        positionSec: Int,
        durationSec: Int,
        lineKey: String?,
        reportAtMs: Long = System.currentTimeMillis()
    ): Result<Unit> = progress.reportProgress(videoId, episodeIndex, positionSec, durationSec, lineKey, reportAtMs)
    suspend fun reportLineFail(videoId: Long, lineKey: String, certRejected: Boolean = false): Result<Unit> =
        progress.reportLineFail(videoId, lineKey, certRejected)
    fun getContinueWatchFlow(): Flow<List<ProgressItemDto>> = progress.getContinueWatchFlow()
    suspend fun getFinishedWatch(): Result<List<ProgressItemDto>> = progress.getFinishedWatch()

    // ---- 设置页 ----
    suspend fun getSourceSites(): Result<List<SourceSiteDto>> = settings.getSourceSites()
    suspend fun getStorageStats(): Result<StorageDto> = settings.getStorageStats()
    suspend fun clearImageCache(): Result<Unit> = settings.clearImageCache()

    data class PlayUrlInfo(
        val playUrl: String,
        val episodeIndex: Int,
        val episodeName: String?,
        val lineKey: String
    )

    companion object {
        /** 复查一页最多列这么多条 */
        private const val REVIEW_PAGE_LIMIT = 100
        /** 拦停分区一页最多列这么多条 */
        private const val BLOCKED_PAGE_LIMIT = 50
    }
}