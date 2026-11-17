package com.redtv.tv.core.data

/**
 * 详情数据（P2-1 拆分）：片详情、下架兜底片名、续播点。
 * [getDetail] 抛 [VideoGoneException] 表示卡片还在、详情已下架。
 */
internal class DetailRepository(context: android.content.Context) : RepositorySupport(context) {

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
}