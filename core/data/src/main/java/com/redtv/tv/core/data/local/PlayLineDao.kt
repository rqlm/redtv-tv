package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class VideoLineStat(
    @ColumnInfo(name = "video_id")
    val videoId: Long,
    @ColumnInfo(name = "line_count")
    val lineCount: Int,
    @ColumnInfo(name = "max_episode")
    val maxEpisode: Int
)

/** 证书普查用：一个 HTTPS 主机 + 代表样本 + 线路条数（按条数降序决定本段先探谁） */
data class HostLineRow(
    @ColumnInfo(name = "host")
    val host: String,
    @ColumnInfo(name = "sampleUrl")
    val sampleUrl: String,
    @ColumnInfo(name = "lineCount")
    val lineCount: Int
)

/** 集数口径修复用：一个线路块的定位键（集名里出现过"数字-数字集"才值得捞出来看） */
data class LineBlockKey(
    @ColumnInfo(name = "video_id")
    val videoId: Long,
    @ColumnInfo(name = "source_site_id")
    val sourceSiteId: Long,
    @ColumnInfo(name = "line_name")
    val lineName: String?
)

/** 线路块里的一个活行：改号只需要 id + 现在的序号 + 集名 */
data class LineBlockRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "episode_index")
    val episodeIndex: Int,
    @ColumnInfo(name = "episode_name")
    val episodeName: String?
)

@Dao
interface PlayLineDao {
    @Query("SELECT * FROM tb_play_line WHERE video_id = :videoId AND deleted = 0 ORDER BY episode_index ASC")
    suspend fun getByVideoId(videoId: Long): List<PlayLineEntity>

    @Query("SELECT * FROM tb_play_line WHERE video_id = :videoId AND episode_index = :episodeIndex AND deleted = 0")
    suspend fun getByEpisode(videoId: Long, episodeIndex: Int): List<PlayLineEntity>

    /**
     * 自动选线的候选（不指定线路时的那一条）。两段排序 = 用户裁定③「备用源只在紧急情况顶上」：
     * 主源段整段排在备用段前面，段内才比权重——备用源的线路权重刷到 999 也抢不过主源的一分。
     * LEFT JOIN + IFNULL：线路对不上源行（源被删/历史脏行）时按主源对待，不能被误降级到最后。
     */
    @Query("""
        SELECT l.* FROM tb_play_line l
        LEFT JOIN tb_source_site s ON s.id = l.source_site_id
        WHERE l.video_id = :videoId AND l.episode_index = :episodeIndex AND l.deleted = 0
        ORDER BY CASE WHEN IFNULL(s.role, 0) = 1 THEN 1 ELSE 0 END ASC, l.weight DESC
    """)
    suspend fun getCandidates(videoId: Long, episodeIndex: Int): List<PlayLineEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(line: PlayLineEntity): Long

    /** Room 会把 UPDATE 语句里的 (col=:p OR (col IS NULL AND :p IS NULL)) 保护子句静默截断成 col=:p，
     *  故 NULL 匹配必须走 IFNULL 哨兵值（SQLite 的 = 永远匹配不了 NULL）。
     *  deleted = 0 同 [setWeight]：这里是"用户刚在这条线路上播放失败"的单线降权，不碰墓碑行，碰了也不会复活。 */
    @Query("UPDATE tb_play_line SET weight = weight + :delta, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND IFNULL(line_name, '##NULL##') = IFNULL(:lineName, '##NULL##') AND deleted = 0")
    suspend fun updateWeight(videoId: Long, siteId: Long, lineName: String?, delta: Int, now: Long = System.currentTimeMillis()): Int

    /** 测速写权用绝对值（见 LineSpeed.weights）：只碰活线路，墓碑行名下的线路不该被任何按 video 维度的批量写复活 */
    @Query("UPDATE tb_play_line SET weight = :weight, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND line_name IS :lineName AND deleted = 0")
    suspend fun setWeight(videoId: Long, siteId: Long, lineName: String?, weight: Int, now: Long = System.currentTimeMillis()): Int

    /** 证书普查用：活线路按 HTTPS 主机归组（主机小写），头部主机优先 */
    @Query("""
        SELECT lower(substr(play_url, 9, instr(substr(play_url, 9), '/') - 1)) AS host,
               MIN(play_url) AS sampleUrl,
               COUNT(*) AS lineCount
        FROM tb_play_line
        WHERE deleted = 0
          AND lower(substr(play_url, 1, 8)) = 'https://'
          AND instr(substr(play_url, 9), '/') > 0
        GROUP BY host
        ORDER BY lineCount DESC
    """)
    suspend fun getHttpsHosts(): List<HostLineRow>

    /** 证书普查降权：整台主机的活线路压到哨兵。prefix 后必须紧跟 '/'，否则 a.com 会误中 a.com.evil */
    @Query("""
        UPDATE tb_play_line SET weight = :weight, update_time = :now
        WHERE deleted = 0
          AND weight <> :weight
          AND lower(substr(play_url, 1, length(:prefix))) = :prefix
          AND substr(play_url, length(:prefix) + 1, 1) = '/'
    """)
    suspend fun setWeightByUrlPrefix(prefix: String, weight: Int, now: Long = System.currentTimeMillis()): Int

    /** 主机恢复可信：只把哨兵行改回采集基线 0，测速得到的正权重一行不碰 */
    @Query("""
        UPDATE tb_play_line SET weight = 0, update_time = :now
        WHERE deleted = 0
          AND weight <= :certWeight
          AND lower(substr(play_url, 1, length(:prefix))) = :prefix
          AND substr(play_url, length(:prefix) + 1, 1) = '/'
    """)
    suspend fun clearCertWeightByUrlPrefix(prefix: String, certWeight: Int, now: Long = System.currentTimeMillis()): Int

    /** 幂等采集用：某视频在某源某线路下已入库的集序号 */
    @Query("SELECT episode_index FROM tb_play_line WHERE video_id = :videoId AND source_site_id = :siteId AND deleted = 0 AND line_name IS :lineName")
    suspend fun getExistingEpisodeIndexes(videoId: Long, siteId: Long, lineName: String?): List<Int>

    /** 形态判定用：该条目活线路的最大集序号（<=1 即电影形态） */
    @Query("SELECT IFNULL(MAX(episode_index), 0) FROM tb_play_line WHERE video_id = :videoId AND deleted = 0")
    suspend fun maxActiveEpisodeIndex(videoId: Long): Int

    /**
     * 集数口径修复用：LIKE 只能粗筛"集名里带 数字-数字集"的线路块，
     * 是不是真打包（整块都是范围名、右端严格递增）交给 EpisodeNaming 判，SQL 里不抄第二遍规则。
     * 十万行活线路里符合 LIKE 的一共没几条，DISTINCT 也只在候选里做。
     */
    @Query("""SELECT DISTINCT video_id, source_site_id, line_name FROM tb_play_line WHERE deleted = 0
        AND (episode_name LIKE '%-%集%' OR episode_name LIKE '%~%集%' OR episode_name LIKE '%～%集%'
            OR episode_name LIKE '%至%集%' OR episode_name LIKE '%到%集%')""")
    suspend fun getRangeNamedBlocks(): List<LineBlockKey>

    /** 同一个 LIKE 口径的逐行版：改号前用它确认这一块的每一行是不是范围名 */
    @Query("""SELECT id, episode_index, episode_name FROM tb_play_line
        WHERE deleted = 0 AND video_id = :videoId AND source_site_id = :siteId
            AND line_name IS :lineName
        ORDER BY episode_index ASC""")
    suspend fun getActiveBlockRows(videoId: Long, siteId: Long, lineName: String?): List<LineBlockRow>

    /** 改号不动 update_time：线路身上的时间戳是清退/回滚认领批次的依据，碰不得 */
    @Query("UPDATE tb_play_line SET episode_index = :episodeIndex WHERE id = :id AND episode_index <> :episodeIndex")
    suspend fun renumberLine(id: Long, episodeIndex: Int): Int

    /** 测速选集用：没有续播点时测最早那一集 */
    @Query("SELECT IFNULL(MIN(episode_index), 0) FROM tb_play_line WHERE video_id = :videoId AND deleted = 0")
    suspend fun minActiveEpisodeIndex(videoId: Long): Int

    @Query("SELECT video_id, COUNT(*) AS line_count, MAX(episode_index) AS max_episode FROM tb_play_line WHERE deleted = 0 GROUP BY video_id")
    suspend fun getActiveLineStats(): List<VideoLineStat>

    /** 同一部剧的两个条目并线：整条搬过去，tb_play_line 没有唯一索引，所以撞不上约束 */
    @Query("UPDATE tb_play_line SET video_id = :keeper, update_time = :now WHERE video_id = :loser")
    suspend fun reassignVideo(loser: Long, keeper: Long, now: Long): Int

    /** 搬完后同 (源站, 线路名, 集序号, 存活态) 只留最早那条 */
    @Query("DELETE FROM tb_play_line WHERE video_id = :keeper AND id NOT IN (SELECT MIN(id) FROM tb_play_line WHERE video_id = :keeper GROUP BY source_site_id, line_name, episode_index, deleted)")
    suspend fun deleteReplicatedLines(keeper: Long): Int

    /** 电影形态并给剧集形态时不搬线：一集都不到的电影线路混进 28 集的条目里，用户会以为线路坏了 */
    @Query("UPDATE tb_play_line SET deleted = 1, update_time = :now WHERE video_id = :videoId AND deleted = 0")
    suspend fun softDeleteAllForVideo(videoId: Long, now: Long): Int

    /** 回滚清退：只认与墓碑同一时间戳软删的那批线路，更早被探活判死的线路不能跟着复活 */
    @Query("UPDATE tb_play_line SET deleted = 0, update_time = :now WHERE video_id = :videoId AND deleted = 1 AND update_time = :purgedAt")
    suspend fun restoreLinesPurgedAt(videoId: Long, purgedAt: Long, now: Long): Int

    /**
     * 墓碑名下的活线路并入墓碑口径：旧版回源重建没有按 video.deleted 过滤，把线路挂到了已清退的条目上。
     * 时间戳对齐所属墓碑的 update_time，这样将来这部真被回滚时 restoreLinesPurgedAt 仍然认得到它们。
     */
    @Query("""UPDATE tb_play_line SET deleted = 1,
        update_time = (SELECT v.update_time FROM tb_video v WHERE v.id = tb_play_line.video_id)
        WHERE deleted = 0 AND video_id IN (SELECT id FROM tb_video WHERE deleted = 1)""")
    suspend fun tombstoneOrphanLines(): Int
}
