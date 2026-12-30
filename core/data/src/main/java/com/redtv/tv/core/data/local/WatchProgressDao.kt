package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchProgressDao {
    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId AND video_id = :videoId LIMIT 1")
    suspend fun getProgress(deviceId: String, videoId: Long): WatchProgressEntity?

    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId ORDER BY update_time DESC LIMIT :limit")
    fun getRecentFlow(deviceId: String, limit: Int): Flow<List<WatchProgressEntity>>

    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId ORDER BY update_time DESC LIMIT :limit")
    suspend fun getRecent(deviceId: String, limit: Int): List<WatchProgressEntity>

    /** 设置页「已看完」要翻得到全部历史，不像首页那样只取最近若干条 */
    @Query("SELECT * FROM tb_watch_progress WHERE device_id = :deviceId ORDER BY update_time DESC")
    suspend fun getAllForDevice(deviceId: String): List<WatchProgressEntity>

    /**
     * 播放进度上报专用：命中 UNIQUE(device_id, video_id) 时只有不比现有行更旧的才覆盖。
     * update_time 必须由调用方在"上报那一刻"取好传进来（而非落库时取），因为并发上报的
     * 提交顺序不定：切集瞬间 15s 周期上报与退出补报同时在 IO 上排队，谁先抢到线程不确定，
     * 少了这道 WHERE 就会让旧集的位置盖掉新集，"继续观看"退回第 1 集从头播。
     *
     * 不能写成 UPSERT：ON CONFLICT DO UPDATE 要 SQLite 3.24，而 Android 10 自带 3.22、
     * Android 9 自带 3.19，minSdk 又是 21，UPSERT 在那些机器上每次上报都抛语法错误、
     * 被 ioResult 吞成日志，表现就是"播得好好的但历史永远空的"。拆成两条通用语句：
     * 没有行就先落一条（IGNORE 让已有行原样不动），再走带单调守卫的 UPDATE。
     */
    @Transaction
    suspend fun reportMonotonic(
        deviceId: String,
        videoId: Long,
        episodeIndex: Int,
        positionSec: Int,
        durationSec: Int,
        lineKey: String?,
        updateTime: Long
    ) {
        insertIfAbsent(
            WatchProgressEntity(
                deviceId = deviceId,
                videoId = videoId,
                episodeIndex = episodeIndex,
                positionSec = positionSec,
                durationSec = durationSec,
                lineKey = lineKey,
                updateTime = updateTime
            )
        )
        bumpMonotonic(deviceId, videoId, episodeIndex, positionSec, durationSec, lineKey, updateTime)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(progress: WatchProgressEntity)

    @Query(
        """
        UPDATE tb_watch_progress SET
            episode_index = :episodeIndex,
            position_sec = :positionSec,
            duration_sec = :durationSec,
            line_key = :lineKey,
            update_time = :updateTime
        WHERE device_id = :deviceId AND video_id = :videoId AND update_time <= :updateTime
        """
    )
    suspend fun bumpMonotonic(
        deviceId: String,
        videoId: Long,
        episodeIndex: Int,
        positionSec: Int,
        durationSec: Int,
        lineKey: String?,
        updateTime: Long
    ): Int

    /** UNIQUE(device_id, video_id)：保留方在该设备已有进度的话，落败方的进度行只能丢掉（用户看的是保留方那份） */
    @Query("DELETE FROM tb_watch_progress WHERE video_id = :loser AND device_id IN (SELECT device_id FROM tb_watch_progress WHERE video_id = :keeper)")
    suspend fun deleteConflicting(loser: Long, keeper: Long): Int

    @Query("UPDATE tb_watch_progress SET video_id = :keeper WHERE video_id = :loser")
    suspend fun reassignVideo(loser: Long, keeper: Long): Int

    /** 电视单片清退只触及已确认影片，历史清理由迁移单独处理。 */
    @Query("DELETE FROM tb_watch_progress WHERE video_id = :videoId")
    suspend fun deleteForReviewedVideo(videoId: Long): Int

    /**
     * 清退即清痕迹：墓碑（deleted=1）与拦停（status=0）都算清退态——这两种条目在读路径
     * （getBriefByIds 带 status=1 AND deleted=0）上都显示不出来、也点不回去，进度留着只是脏数据。
     * 活条目的进度一行都不碰。
     */
    @Query("DELETE FROM tb_watch_progress WHERE video_id IN (SELECT id FROM tb_video WHERE deleted = 1 OR status = 0)")
    suspend fun deleteProgressOfPurged(): Int
}
