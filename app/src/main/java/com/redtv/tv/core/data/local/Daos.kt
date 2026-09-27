package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class VideoEpisodeCount(
    @ColumnInfo(name = "video_id")
    val videoId: Long,
    @ColumnInfo(name = "episode_count")
    val episodeCount: Int
)

@Dao
interface VideoDao {
    @Query("SELECT * FROM tb_video WHERE status = 1 AND deleted = 0 ORDER BY create_time DESC LIMIT :limit")
    suspend fun getLatest(limit: Int): List<VideoEntity>

    @Query("SELECT * FROM tb_video WHERE status = 1 AND deleted = 0 ORDER BY category ASC, create_time DESC LIMIT :limit")
    suspend fun getCatalog(limit: Int): List<VideoEntity>

    @Query("SELECT * FROM tb_video WHERE id = :videoId AND status = 1 AND deleted = 0 LIMIT 1")
    suspend fun getById(videoId: Long): VideoEntity?

    @Query("SELECT COUNT(*) FROM tb_video WHERE status = 1 AND deleted = 0")
    suspend fun countActive(): Int

    @Query("SELECT DISTINCT category FROM tb_video WHERE status = 1 AND deleted = 0 ORDER BY category")
    suspend fun getCategories(): List<String>

    /** 集数 = 单条线路的最大集序号（同一部剧在多源多线路各有完整一套，不能按总行数计） */
    @Query("SELECT video_id, MAX(episode_index) as episode_count FROM tb_play_line WHERE deleted = 0 GROUP BY video_id")
    suspend fun getEpisodeCountsRaw(): List<VideoEpisodeCount>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(video: VideoEntity): Long

    @Query("SELECT * FROM tb_video WHERE dedup_key = :dedupKey LIMIT 1")
    suspend fun findByDedupKey(dedupKey: String): VideoEntity?

    /** 三项两同查重的候选池：归一剧名相同（dedup_key 前缀）或简介逐字相同；含 deleted=1 的墓碑行，命中即永久拒绝 */
    @Query("SELECT * FROM tb_video WHERE dedup_key LIKE :titlePrefix ESCAPE '\\' OR (description IS NOT NULL AND description = :desc) LIMIT 20")
    suspend fun findDedupCandidates(titlePrefix: String, desc: String): List<VideoEntity>

    @Query("SELECT dedup_key FROM tb_video WHERE deleted = 0")
    suspend fun getAllDedupKeys(): List<String>
}

@Dao
interface PlayLineDao {
    @Query("SELECT * FROM tb_play_line WHERE video_id = :videoId AND deleted = 0 ORDER BY episode_index ASC")
    suspend fun getByVideoId(videoId: Long): List<PlayLineEntity>

    @Query("SELECT * FROM tb_play_line WHERE video_id = :videoId AND episode_index = :episodeIndex AND deleted = 0")
    suspend fun getByEpisode(videoId: Long, episodeIndex: Int): List<PlayLineEntity>

    @Query("SELECT * FROM tb_play_line WHERE video_id = :videoId AND episode_index = :episodeIndex AND deleted = 0 ORDER BY weight DESC")
    suspend fun getCandidates(videoId: Long, episodeIndex: Int): List<PlayLineEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(line: PlayLineEntity): Long

    /** Room 会把 UPDATE 语句里的 (col=:p OR (col IS NULL AND :p IS NULL)) 保护子句静默截断成 col=:p，
     *  故 NULL 匹配必须走 IFNULL 哨兵值（SQLite 的 = 永远匹配不了 NULL） */
    @Query("UPDATE tb_play_line SET weight = weight + :delta, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND IFNULL(line_name, '##NULL##') = IFNULL(:lineName, '##NULL##')")
    suspend fun updateWeight(videoId: Long, siteId: Long, lineName: String?, delta: Int, now: Long = System.currentTimeMillis()): Int

    /** 幂等采集用：某视频在某源某线路下已入库的集序号 */
    @Query("SELECT episode_index FROM tb_play_line WHERE video_id = :videoId AND source_site_id = :siteId AND deleted = 0 AND (line_name = :lineName OR (line_name IS NULL AND :lineName IS NULL))")
    suspend fun getExistingEpisodeIndexes(videoId: Long, siteId: Long, lineName: String?): List<Int>
}

@Dao
interface WatchProgressDao {
    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId AND video_id = :videoId LIMIT 1")
    suspend fun getProgress(deviceId: String, videoId: Long): WatchProgressEntity?

    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId ORDER BY update_time DESC LIMIT :limit")
    fun getRecentFlow(deviceId: String, limit: Int): Flow<List<WatchProgressEntity>>

    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId ORDER BY update_time DESC LIMIT :limit")
    suspend fun getRecent(deviceId: String, limit: Int): List<WatchProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: WatchProgressEntity)
}

@Dao
interface SourceSiteDao {
    @Query("SELECT * FROM tb_source_site WHERE status = 1 ORDER BY id")
    suspend fun getAllActive(): List<SourceSiteEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(sites: List<SourceSiteEntity>): List<Long>
}

@Dao
interface TargetDao {
    @Query("SELECT * FROM tb_target_list WHERE status = 1 ORDER BY sort_order ASC LIMIT :limit")
    suspend fun getFeatured(limit: Int): List<TargetVideoEntity>
}
