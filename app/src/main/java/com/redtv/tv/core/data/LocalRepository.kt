package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.DeviceId
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.VideoBriefRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 全部影视一次取回的上限：与首页网格懒加载配合，DB 层不再分片 */
private const val CATALOG_LIMIT = 1500

class LocalRepository(
    private val context: Context
) {
    private val db by lazy { AppDatabase.getDatabase(context) }
    private val deviceId by lazy { DeviceId.get(context) }

    /** 检查数据库是否已初始化（有视频数据） */
    suspend fun isInitialized(): Boolean = withContext(Dispatchers.IO) {
        db.videoDao().countActive() > 0
    }

    // ---- 首页一屏数据（轮播 + 最新入库 + 继续观看 + 全部影视）----
    suspend fun getHomeScreen(): Result<HomeScreenDto> = withContext(Dispatchers.IO) {
        try {
            val latest = db.videoDao().getLatestBrief(24)

            val targets = db.targetDao().getFeatured(12)
            val featured = if (targets.isEmpty()) {
                latest.take(12)
            } else {
                // 片单顺序即展示顺序，批量取回后按入参重排
                val byId = briefByIds(targets.map { it.videoId })
                targets.mapNotNull { byId[it.videoId] }
            }

            val progresses = db.progressDao().getRecent(deviceId, 12)
            val videoById = briefByIds(progresses.map { it.videoId })
            val continueWatch = progresses.mapNotNull { progress ->
                videoById[progress.videoId]?.let { video ->
                    ProgressItemDto(
                        videoId = video.id,
                        title = video.title,
                        coverUrl = video.coverUrl,
                        category = video.category,
                        episodeIndex = progress.episodeIndex,
                        positionSec = progress.positionSec,
                        durationSec = progress.durationSec
                    )
                }
            }

            val allVideos = db.videoDao().getCatalogBrief(CATALOG_LIMIT)

            Result.success(
                HomeScreenDto(
                    featured = featured.map { it.toDto() },
                    latest = latest.map { it.toDto() },
                    continueWatch = continueWatch,
                    allVideos = allVideos.map { it.toDto() }
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("LocalRepository", "getHomeScreen失败", e)
            Result.failure(e)
        }
    }

    /** 批量取卡片：Room 对空集合会生成非法的 IN ()，先挡掉 */
    private suspend fun briefByIds(ids: List<Long>): Map<Long, VideoBriefRow> =
        if (ids.isEmpty()) emptyMap() else db.videoDao().getBriefByIds(ids).associateBy { it.id }

    // ---- 详情数据 ----
    suspend fun getDetail(videoId: Long): Result<VideoDetailDto> = withContext(Dispatchers.IO) {
        try {
            val video = db.videoDao().getById(videoId)
                ?: return@withContext Result.failure(Exception("视频不存在"))

            val lines = db.playLineDao().getByVideoId(videoId)
                .groupBy { "${it.sourceSiteId}#${it.lineName ?: "line${it.sourceSiteId}"}" }
                .map { (groupKey, episodes) ->
                    LineDto(
                        lineKey = groupKey,
                        lineName = episodes.first().lineName ?: "line${episodes.first().sourceSiteId}",
                        weight = episodes.maxOf { it.weight },
                        episodes = episodes.map { ep ->
                            EpisodeDto(
                                episodeIndex = ep.episodeIndex,
                                episodeName = ep.episodeName
                            )
                        }
                    )
                }
                .sortedByDescending { it.weight }

            val progress = db.progressDao().getProgress(deviceId, videoId)

            Result.success(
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
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- 播放请求（直连上游，无 token）----
    suspend fun requestPlay(videoId: Long, episodeIndex: Int, lineKey: String?): Result<PlayUrlInfo> = withContext(Dispatchers.IO) {
        try {
            val candidates = if (lineKey != null) {
                val (siteIdStr, lineName) = lineKey.split("#", limit = 2)
                val siteId = siteIdStr.toLongOrNull() ?: 0L
                db.playLineDao().getByEpisode(videoId, episodeIndex)
                    .filter { it.sourceSiteId == siteId && it.lineName == lineName }
            } else {
                db.playLineDao().getCandidates(videoId, episodeIndex)
            }

            if (candidates.isEmpty()) {
                return@withContext Result.failure(Exception("无可用线路"))
            }

            val selected = candidates.first()
            Result.success(
                PlayUrlInfo(
                    playUrl = selected.playUrl,
                    episodeIndex = selected.episodeIndex,
                    episodeName = selected.episodeName,
                    lineKey = "${selected.sourceSiteId}#${selected.lineName}"
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- 进度上报 ----
    suspend fun reportProgress(
        videoId: Long,
        episodeIndex: Int,
        positionSec: Int,
        durationSec: Int,
        lineKey: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.progressDao().upsert(
                com.redtv.tv.core.data.local.WatchProgressEntity(
                    deviceId = deviceId,
                    videoId = videoId,
                    episodeIndex = episodeIndex,
                    positionSec = positionSec,
                    durationSec = durationSec,
                    lineKey = lineKey,
                    updateTime = System.currentTimeMillis()
                )
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- 线路失败反馈（本地降权）----
    suspend fun reportLineFail(videoId: Long, lineKey: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val parts = lineKey.split("#", limit = 2)
            if (parts.size != 2) return@withContext Result.success(Unit)

            val siteId = parts[0].toLongOrNull() ?: return@withContext Result.success(Unit)
            val lineName = parts[1].takeIf { it.isNotBlank() && it != "null" }

            db.playLineDao().updateWeight(
                videoId = videoId,
                siteId = siteId,
                lineName = lineName,
                delta = -PlayLineEntity.WEIGHT_DECAY
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- 继续观看（Flow 用于实时刷新）----
    fun getContinueWatchFlow(limit: Int = 12): Flow<List<ProgressItemDto>> {
        return db.progressDao().getRecentFlow(deviceId, limit).map { progresses ->
            progresses.mapNotNull { progress ->
                db.videoDao().getById(progress.videoId)?.let { video ->
                    ProgressItemDto(
                        videoId = video.id,
                        title = video.title,
                        coverUrl = video.coverUrl,
                        category = video.category,
                        episodeIndex = progress.episodeIndex,
                        positionSec = progress.positionSec,
                        durationSec = progress.durationSec
                    )
                }
            }
        }
    }

    data class PlayUrlInfo(
        val playUrl: String,
        val episodeIndex: Int,
        val episodeName: String?,
        val lineKey: String
    )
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
