package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

internal const val SEARCH_VIDEO_BRIEF_SQL = """SELECT v.id, v.title, v.year, v.category, v.cover_url,
    IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episode_count
    FROM tb_video v WHERE v.status = 1 AND v.deleted = 0 AND v.mod1_state = 1
    AND v.title LIKE :pattern ESCAPE '\'
    ORDER BY v.create_time DESC, v.id DESC LIMIT :limit"""

@Dao
interface VideoDao {
    @Query(SEARCH_VIDEO_BRIEF_SQL)
    suspend fun searchBrief(pattern: String, limit: Int): List<VideoBriefRow>

    /* 首页卡片一律走瘦投影：整表 VideoEntity 会把简介和 remote_* 列一起拉进内存，
       集数用相关子查询按 video_id 索引点查（反向扫到第一条活线路即停），
       不再对 tb_play_line 十万行做 GROUP BY —— 实测一次 GROUP BY 470ms，而一次要回的卡片只有几十条 */
    @Query("""SELECT v.id, v.title, v.year, v.category, v.cover_url,
        IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episode_count
        FROM tb_video v WHERE v.status = 1 AND v.deleted = 0 AND v.mod1_state = 1
        ORDER BY v.create_time DESC LIMIT :limit""")
    suspend fun getLatestBrief(limit: Int): List<VideoBriefRow>

    /**
     * 首页「全部影视」的目录键：全量取回，只要 id + 集数。
     *
     * 两条性质都是承重结构，改动前先读设计文档
     * docs/superpowers/specs/2026-10-22-home-catalog-paging-design.md §4.1/§6.5：
     *  - **没有 LIMIT**：目录的条数就是表头那个数字，静默截断会让"全部影视"名不副实
     *    （旧口径是 `CatalogWindow.LIMIT = 1500` 封顶 + 触顶打一条 Log.w，分页化后二者都成了死代码，S3 已删）；
     *  - **有 `v.id DESC` 兜底排序键**：同 `create_time` 的条目在没有兜底键时顺序由查询计划决定，
     *    分页之下顺序漂移直接表现为"翻页看到重复卡/漏卡"。
     */
    @Query("""SELECT v.id AS id,
        IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episodeCount
        FROM tb_video v WHERE v.status = 1 AND v.deleted = 0 AND v.mod1_state = 1
        ORDER BY v.category ASC, v.create_time DESC, v.id DESC""")
    suspend fun getCatalogKeys(): List<CatalogKeyRow>

    /** 轮播位批量取卡片：省掉逐个 getById 的 N+1；返回顺序不保证，调用方按入参顺序重排 */
    @Query("""SELECT v.id, v.title, v.year, v.category, v.cover_url,
        IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episode_count
        FROM tb_video v WHERE v.id IN (:ids) AND v.status = 1 AND v.deleted = 0 AND v.mod1_state = 1""")
    suspend fun getBriefByIds(ids: List<Long>): List<VideoBriefRow>

    @Query("SELECT * FROM tb_video WHERE id = :videoId AND status = 1 AND deleted = 0 AND mod1_state = 1 LIMIT 1")
    suspend fun getById(videoId: Long): VideoEntity?

    /** 下架提示条要报得出片名，墓碑行也得查得到，所以刻意不带 status/deleted 过滤 */
    @Query("SELECT title FROM tb_video WHERE id = :videoId LIMIT 1")
    suspend fun getTitleById(videoId: Long): String?

    @Query("SELECT COUNT(*) FROM tb_video WHERE status = 1 AND deleted = 0")
    suspend fun countActive(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(video: VideoEntity): Long

    @Query("SELECT * FROM tb_video WHERE dedup_key = :dedupKey LIMIT 1")
    suspend fun findByDedupKey(dedupKey: String): VideoEntity?

    /**
     * 页级批量查重（2026-12-18 P3 入库批量化）：一次取回这一页所有 dedup_key 对应的已存在行。
     * dedup_key 有唯一索引，结果与逐条 [findByDedupKey] 等价；调用方传空集合前先挡掉（Room 的 IN () 非法）。
     */
    @Query("SELECT * FROM tb_video WHERE dedup_key IN (:keys)")
    suspend fun findByDedupKeys(keys: List<String>): List<VideoEntity>

    /** 形态闸门用：同归一剧名下是否已有"多集形态"的活条目（集数取活线路最大集序号） */
    @Query("""SELECT COUNT(*) FROM tb_video v
        WHERE v.deleted = 0 AND v.dedup_key LIKE :titlePrefix ESCAPE '\'
        AND IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l
            WHERE l.video_id = v.id AND l.deleted = 0), 0) > 1""")
    suspend fun countActiveSeriesWithTitle(titlePrefix: String): Int

    /** 三项两同查重的候选池：剥名模糊前缀命中 dedup_key，或简介逐字相同；含 deleted=1 的墓碑行，命中即永久拒绝 */
    @Query("SELECT * FROM tb_video WHERE dedup_key LIKE :loosePrefix ESCAPE '\\' OR (description IS NOT NULL AND description = :desc) LIMIT 20")
    suspend fun findDedupCandidates(loosePrefix: String, desc: String): List<VideoEntity>

    @Query("SELECT dedup_key FROM tb_video WHERE deleted = 0")
    suspend fun getAllDedupKeys(): List<String>

    @Query("SELECT id, title, year, description FROM tb_video WHERE deleted = 0 AND status = 1")
    suspend fun getActiveForDedup(): List<DedupVideoRow>

    /** 合并落败方：软删留墓碑，dedup_key 还在，采集端命中即永久拒绝 */
    @Query("UPDATE tb_video SET deleted = 1, status = 0, update_time = :now WHERE id = :id")
    suspend fun markTombstone(id: Long, now: Long): Int

    /** 分类校正用：老设备的 id 未必与 asset 库一致，按标题+年份定位；NULL 匹配走 SQL 的 IS（NULL 安全比较） */
    @Query("UPDATE tb_video SET category = :category, update_time = :now WHERE title = :title AND year IS :year AND deleted = 0")
    suspend fun updateCategoryByTitleYear(title: String, year: String?, category: String, now: Long = System.currentTimeMillis()): Int

    /**
     * 换封面用，同样按标题+年份定位。刻意不动 update_time：首页排序认的是 create_time，
     * 而墓碑回滚是按 video.update_time 认领线路的，这里蹭一下时间戳就会把那条口径搅浑。
     */
    @Query("UPDATE tb_video SET cover_url = :cover WHERE title = :title AND year IS :year AND deleted = 0")
    suspend fun updateCoverByTitleYear(title: String, year: String?, cover: String): Int

    /**
     * 清退用：先按标题+年份取回活条目 id，线路要跟着软删，不能一句 UPDATE 带过。
     * `status = 1` 是 MOD-1 之后加的：拦停行也是 `deleted = 0`，不隔开就会被开机普查写成墓碑，
     * 而拦停的原话是「可查、可一键复活」。
     */
    @Query("SELECT id FROM tb_video WHERE title = :title AND year IS :year AND deleted = 0 AND status = 1")
    suspend fun getActiveIdsByTitleYear(title: String, year: String?): List<Long>

    /**
     * 赛事清扫用：标题逐日变化，进不了按标题+年份的清单，只能把活条目的标题交给词表判。
     * 同上，`status = 1` 把模型拦停的行隔在普查之外。
     */
    @Query("SELECT id, title FROM tb_video WHERE deleted = 0 AND status = 1")
    suspend fun getActiveTitleRows(): List<VideoTitleRow>

    /**
     * 简介回填候选：活条目里短到不可能是真简介的那些。
     * 是不是"空/占位"交给 SynopsisGate.rejectsBlankSynopsis 判——SQL 里不抄第二遍占位文案规则。
     */
    @Query("SELECT id, title, description FROM tb_video WHERE deleted = 0 AND IFNULL(LENGTH(description), 0) <= :maxLen")
    suspend fun getShortSynopsisRows(maxLen: Int): List<VideoSynopsisRow>

    /** 比对旧值再写：并发采集若已补上简介就不覆盖。回填只动 description，不碰 update_time */
    @Query("UPDATE tb_video SET description = :text WHERE id = :id AND deleted = 0 AND IFNULL(description, '') = :expect")
    suspend fun backfillSynopsis(id: Long, text: String, expect: String): Int

    /** 存量补判的一批：按 id 升序、游标可中断续跑；只判"活且可见"的行，拦停行不重复判 */
    @Query("""SELECT id, title, description FROM tb_video
        WHERE deleted = 0 AND status = 1 AND id > :afterId
        ORDER BY id ASC LIMIT :limit""")
    suspend fun getMod1BackfillRows(afterId: Long, limit: Int): List<Mod1BackfillRow>

    /** 补判写回：三态与可见性同一次落盘，避免"状态写了、可见性没写"的半截行 */
    @Query("UPDATE tb_video SET mod1_state = :state, status = :status, update_time = :now WHERE id = :id")
    suspend fun applyMod1(id: Long, state: Int, status: Int, now: Long): Int

    /**
     * 单集形态清扫用：活线路最大集序号**恰好**为 1 才算单集——一行是 0 集的条目通常是被探活判死了线路的
     * 正常剧集，跟着清退就永久拒采了。年份按整数比，无年份落 0 一并清退（与采集端 rejectsSingleEpisode 同口径）。
     * `v.status = 1` 同上一条普查：模型拦停的行不在这一次清扫的账上。
     */
    @Query("""SELECT v.id FROM tb_video v WHERE v.deleted = 0 AND v.status = 1
        AND (SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0) = 1
        AND IFNULL(CAST(v.year AS INTEGER), 0) < :cutoffYear""")
    suspend fun getActiveSingleEpisodeIds(cutoffYear: Int): List<Long>

    @Query("SELECT id, update_time FROM tb_video WHERE title = :title AND year IS :year AND deleted = 1")
    suspend fun getTombstonesByTitleYear(title: String, year: String?): List<VideoTombstoneRow>

    @Query("UPDATE tb_video SET deleted = 0, status = 1, mod1_state = 1, update_time = :now WHERE id = :id")
    suspend fun restoreFromTombstone(id: Long, now: Long): Int

    /**
     * 墓碑口径归一：离线改库与旧版采集都留过 deleted=1 却 status=1 的行。
     * 只改 status、不动 update_time——回滚清退是按墓碑身上的时间戳认领线路的，改了就再也认不回来。
     */
    @Query("UPDATE tb_video SET status = 0 WHERE deleted = 1 AND status = 1")
    suspend fun normalizeTombstoneStatus(): Int

    /**
     * 采后复查队列：只看上次复查之后入库、且**模型判待确认**的活条目，**最早在前**。
     *
     * 状态判据落在 `mod1_state = 2` 上，不再带「豆瓣证据缺口 / 长题名」那套入队条件：
     * 那些是给人看的红线标记，标红不等于该检查。判符合的活条目已由模型放行，不进这一页。
     *
     * 游标是「大于」语义：只有升序取最早一页、把游标推到本页最新一条，下一轮才正好接上
     * 没显示过的那批；反过来按 DESC 取最新一页，推完游标会把更早的条目永久压在下面（DEF-R-A）。
     *
     * 简介取前 384 字：新模型按 384 字窗口打分，投影比它窄就会算出第二个分，
     * 于是"采集时判待确认、复查页显示另一档"（两边宽度由 `ReviewSynopsisWiringTest` 钉住）。
     */
    @Query("""SELECT v.id AS video_id, v.title, v.year, v.category,
        SUBSTR(v.description, 1, 384) AS synopsis, v.create_time AS createTime,
        s.name AS source_name,
        IFNULL((SELECT COUNT(*) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS line_count,
        IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episode_count,
        (SELECT COUNT(*) FROM tb_watch_progress p WHERE p.video_id = v.id) AS progress_count,
        v.mod1_state
        FROM tb_video v LEFT JOIN tb_source_site s ON s.id = v.source_site_id
        WHERE v.deleted = 0 AND v.status = 1 AND v.mod1_state = 2
          AND (v.create_time > :sinceMs OR (v.create_time = :sinceMs AND v.id > :sinceId))
        ORDER BY v.create_time ASC, v.id ASC LIMIT :limit""")
    suspend fun getReviewRows(sinceMs: Long, sinceId: Long, limit: Int): List<ReviewRow>

    /**
     * 「待查几部」：与 [getReviewRows] **同一段谓词**，于是左列数字和点进去的队列永远对得上。
     * 判据已经在库里（采集时写好的三态），这里只需一个 COUNT，不再重跑模型或查豆瓣证据。
     */
    @Query("""SELECT COUNT(*) FROM tb_video v
        WHERE v.deleted = 0 AND v.status = 1 AND v.mod1_state = 2
          AND (v.create_time > :sinceMs OR (v.create_time = :sinceMs AND v.id > :sinceId))""")
    suspend fun countReviewDoubtRows(sinceMs: Long, sinceId: Long): Int

    /** 只接受仍在待查队列里的同一部片，过期卡片不得清退。 */
    @Query("""UPDATE tb_video SET deleted = 1, status = 0, update_time = :now
        WHERE id = :videoId AND status = 1 AND deleted = 0 AND mod1_state = 2
          AND title = :title AND IFNULL(year, '') = :year AND create_time = :created""")
    suspend fun markReviewedTombstone(videoId: Long, title: String, year: String, created: Long, now: Long): Int

    /** 拦停分区的一页。降序向前读，与待查游标相互独立。来源缺失时仍须保留影片。 */
    @Query("""SELECT v.id AS video_id, v.title, v.year, v.create_time AS createTime,
        s.name AS source_name, v.category, SUBSTR(v.description, 1, 384) AS synopsis,
        IFNULL((SELECT COUNT(*) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS line_count
        FROM tb_video v LEFT JOIN tb_source_site s ON s.id = v.source_site_id
        WHERE v.deleted = 0 AND v.status = 0
          AND (:beforeMs IS NULL OR v.create_time < :beforeMs OR (v.create_time = :beforeMs AND v.id < :beforeId))
        ORDER BY v.create_time DESC, v.id DESC LIMIT :limit""")
    suspend fun getBlockedRows(limit: Int, beforeMs: Long?, beforeId: Long): List<BlockedRow>

    /** 拦停总数：谓词必须与 getBlockedRows 同口径，否则页脚的总数和列出的那一页会互相打脸 */
    @Query("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0")
    suspend fun countBlockedRows(): Int

    /** 放行只改状态，不检查或补充线路 */
    @Query("UPDATE tb_video SET status = 1, mod1_state = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0")
    suspend fun releaseBlocked(id: Long, now: Long = System.currentTimeMillis()): Int
}
