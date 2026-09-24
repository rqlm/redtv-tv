package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class VideoEpisodeCount(
    @ColumnInfo(name = "video_id")
    val videoId: Long,
    @ColumnInfo(name = "episode_count")
    val episodeCount: Int
)

data class StatusCountRow(
    @ColumnInfo(name = "status")
    val status: Int,
    @ColumnInfo(name = "deleted")
    val deleted: Int,
    @ColumnInfo(name = "cnt")
    val count: Int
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

    @Query("SELECT status, deleted, COUNT(*) as cnt FROM tb_video GROUP BY status, deleted")
    suspend fun getStatusDistribution(): List<StatusCountRow>

    @Query("SELECT DISTINCT category FROM tb_video WHERE status = 1 AND deleted = 0 ORDER BY category")
    suspend fun getCategories(): List<String>

    /** 集数 = 单条线路的最大集序号（同一部剧在多源多线路各有完整一套，不能按总行数计） */
    @Query("SELECT video_id, MAX(episode_index) as episode_count FROM tb_play_line WHERE deleted = 0 GROUP BY video_id")
    suspend fun getEpisodeCountsRaw(): List<VideoEpisodeCount>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(video: VideoEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(videos: List<VideoEntity>): List<Long>

    @Update
    suspend fun update(video: VideoEntity)

    @Query("UPDATE tb_video SET status = 0, deleted = 1, update_time = :now WHERE id = :videoId")
    suspend fun softDelete(videoId: Long, now: Long = System.currentTimeMillis())

    @Query("SELECT * FROM tb_video WHERE dedup_key = :dedupKey LIMIT 1")
    suspend fun findByDedupKey(dedupKey: String): VideoEntity?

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

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(lines: List<PlayLineEntity>): List<Long>

    @Query("UPDATE tb_play_line SET weight = weight + :delta, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND line_name = :lineName")
    suspend fun updateWeight(videoId: Long, siteId: Long, lineName: String?, delta: Int, now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE tb_play_line SET deleted = 1, update_time = :now WHERE video_id IN (:videoIds)")
    suspend fun softDeleteByVideoIds(videoIds: List<Long>, now: Long = System.currentTimeMillis())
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

    @Query("DELETE FROM tb_watch_progress WHERE device_id = :deviceId AND video_id = :videoId")
    suspend fun delete(deviceId: String, videoId: Long)
}

@Dao
interface SourceSiteDao {
    @Query("SELECT * FROM tb_source_site WHERE status = 1 ORDER BY id")
    suspend fun getAllActive(): List<SourceSiteEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(site: SourceSiteEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(sites: List<SourceSiteEntity>): List<Long>
}

@Dao
interface TargetDao {
    @Query("SELECT * FROM tb_target_list WHERE status = 1 ORDER BY sort_order ASC LIMIT :limit")
    suspend fun getFeatured(limit: Int): List<TargetVideoEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(target: TargetVideoEntity): Long
}
