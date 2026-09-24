package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.DeviceId
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.CatalogDto
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.HomeDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.data.VideoDetailDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class LocalRepository(
    private val context: Context
) {
    private val db by lazy { AppDatabase.getDatabase(context) }
    private val deviceId by lazy { DeviceId.get(context) }

    /** 检查数据库是否已初始化（有视频数据） */
    suspend fun isInitialized(): Boolean = withContext(Dispatchers.IO) {
        db.videoDao().countActive() > 0
    }

    // ---- 首页数据 ----
    suspend fun getHome(): Result<HomeDto> = withContext(Dispatchers.IO) {
        try {
            val latestVideos = db.videoDao().getLatest(24)
            val featuredVideos = db.targetDao().getFeatured(12)
            val episodeCountsRaw = db.videoDao().getEpisodeCountsRaw()
            val episodeCounts = episodeCountsRaw.associate { it.videoId to it.episodeCount }

            val featured = if (featuredVideos.isNotEmpty()) {
                featuredVideos.mapNotNull { target ->
                    db.videoDao().getById(target.videoId)?.toBrief(episodeCounts)
                }
            } else {
                latestVideos.take(12).map { it.toBrief(episodeCounts) }
            }

            val latest = latestVideos.take(24).map { it.toBrief(episodeCounts) }
            val continueWatch = db.progressDao().getRecent(deviceId, 12).map { progress ->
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
            }.filterNotNull()

            Result.success(HomeDto(featured, latest, continueWatch))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- 目录数据 ----
    suspend fun getCatalog(): Result<CatalogDto> = withContext(Dispatchers.IO) {
        try {
            val totalAll = db.videoDao().countActive()
            
            // 调试：查询所有状态分布
            val statusDist = db.videoDao().getStatusDistribution()
            android.util.Log.d("LocalRepository", "数据库状态分布: ${statusDist.joinToString("; ") { "status=${it.status},deleted=${it.deleted}->${it.count}条" }}")
            android.util.Log.d("LocalRepository", "数据库统计: countActive=$totalAll")
            
            val videos = db.videoDao().getCatalog(1500)
            val categories = db.videoDao().getCategories()
            val episodeCountsRaw = db.videoDao().getEpisodeCountsRaw()
            val episodeCounts = episodeCountsRaw.associate { it.videoId to it.episodeCount }

            android.util.Log.d("LocalRepository", "getCatalog返回: ${videos.size}条, 分类数: ${categories.size}")
            
            Result.success(
                CatalogDto(
                    total = videos.size,
                    categories = categories,
                    videos = videos.map { it.toBrief(episodeCounts) }
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("LocalRepository", "getCatalog失败", e)
            Result.failure(e)
        }
    }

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
private fun com.redtv.tv.core.data.local.VideoEntity.toBrief(episodeCounts: Map<Long, Int>): VideoBriefDto {
    return VideoBriefDto(
        id = this.id,
        title = this.title,
        year = this.year,
        category = this.category,
        coverUrl = this.coverUrl,
        episodeCount = episodeCounts[this.id] ?: 0
    )
}
