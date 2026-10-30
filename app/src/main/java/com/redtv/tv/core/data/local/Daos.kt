package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * 清退清单的一条条目键（`RedLinePurgeMigration.PURGES`）。当前仅作数据载体：
 * Room 2.6.1 不支持把 POJO 展开成 `:key.title`/`:key.year` 查询参数，DAO 仍走标量参数。
 * year=null 是库里"本就没有年份"的合法值：SQL 统一用 `IS` 做 NULL 安全比较，不能用 `=`。
 */
data class TitleYear(val title: String, val year: String?)

/**
 * 首页卡片投影：集数 = 单条线路的最大集序号（同一部剧在多源多线路各有完整一套，不能按总行数计）
 */
data class VideoBriefRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "year")
    val year: String?,
    @ColumnInfo(name = "category")
    val category: String?,
    @ColumnInfo(name = "cover_url")
    val coverUrl: String?,
    @ColumnInfo(name = "episode_count")
    val episodeCount: Int
)

/**
 * 首页目录键：只要 id + 判"看完"要用的集数，不带 title/cover —— 全量取回也只有几十 KB。
 * 目录的序、滤、计数由这份全量列表权威决定，卡面再按窗口回表取（Paging 3，见
 * docs/superpowers/specs/2026-10-22-home-catalog-paging-design.md §4）。
 */
data class CatalogKeyRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "episodeCount")
    val episodeCount: Int
)

/** 存量查重用的瘦投影：整表 VideoEntity 带封面和简介，986 行没必要全拉 */
data class DedupVideoRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "year")
    val year: String?,
    @ColumnInfo(name = "description")
    val description: String?
)

/** 清退迁移扫描用：只要 id 和标题，赛事词表回 Kotlin 判，936 行犯不着把简介一起拉进内存 */
data class VideoTitleRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String
)

/** 简介回填用的一行：是不是"空/占位简介"由 SynopsisGate 判，SQL 只做长度粗筛 */
data class VideoSynopsisRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "description")
    val description: String?
)

/** 存量补判的一行：只要打分用的三列 */
data class Mod1BackfillRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "description")
    val description: String?
)

/** 采后复查队列的一行：来源站点名与线路数是 JOIN/子查询算出来的，不在 tb_video 里 */
data class ReviewRow(
    @ColumnInfo(name = "video_id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "year")
    val year: String?,
    @ColumnInfo(name = "category")
    val category: String?,
    @ColumnInfo(name = "synopsis")
    val synopsis: String?,
    @ColumnInfo(name = "createTime")
    val createTime: Long,
    @ColumnInfo(name = "source_name")
    val sourceName: String?,
    @ColumnInfo(name = "line_count")
    val lineCount: Int,
    @ColumnInfo(name = "episode_count")
    val episodeCount: Int,
    @ColumnInfo(name = "mod1_state")
    val mod1State: Int,
)

/**
 * 设置页计数的一行：只带判据要的那四列。
 * 计数要逐条算模型分与豆瓣证据，但不必带线路数与 category——那是复查卡片才用的重字段。
 *
 * `synopsis` 是**查询投影**，不是 schema：库里本来就有 `tb_video.description` 这一列，
 * 这里只是按 [getReviewRows] 同一个宽度截进来看，不加列、不 bump 版本、不写迁移。
 */
data class ReviewKeyRow(
    @ColumnInfo(name = "video_id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "year")
    val year: String?,
    @ColumnInfo(name = "synopsis")
    val synopsis: String?,
    @ColumnInfo(name = "mod1_state")
    val mod1State: Int,
)

/** 拦停分区的一行：status=0 且未删，只给人看、不参与任何读路径 */
data class BlockedRow(
    @ColumnInfo(name = "video_id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "year")
    val year: String?,
    @ColumnInfo(name = "createTime")
    val createTime: Long,
    @ColumnInfo(name = "line_count")
    val lineCount: Int
)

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

/** 回滚清退用：墓碑行连它被打上墓碑那一刻的时间戳，靠它认领同一批软删的线路 */
data class VideoTombstoneRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "update_time")
    val purgedAt: Long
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
interface VideoDao {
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
     * 采后复查队列：只看上次复查之后入库的活条目，**最早在前**。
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
        v.mod1_state
        FROM tb_video v LEFT JOIN tb_source_site s ON s.id = v.source_site_id
        WHERE v.deleted = 0 AND v.status = 1 AND v.create_time > :sinceMs
        ORDER BY v.create_time ASC LIMIT :limit""")
    suspend fun getReviewRows(sinceMs: Long, limit: Int): List<ReviewRow>

    /**
     * 设置页计数的扫描窗：与 [getReviewRows] **同一段谓词、同一个方向**，只少了几列重字段。
     * 计数现在要逐条算模型分与豆瓣证据，不能再靠一条 COUNT 了事；但它也不必把 category 和
     * 两条线路子查询拉进内存——设置页每次进来都会跑它。
     *
     * 简介这一列**必须与 [getReviewRows] 截同一个宽度**（`SUBSTR(..., 1, 384)`）：模型按简介打分，
     * 两边一宽一窄，同一个条目就能算出两个通道、两个分，于是「设置页写 3 部、进去是空的」
     * （见 `LocalRepository.countReviewPending` 的那段注释）。由 `ReviewSynopsisWiringTest` 钉住。
     */
    @Query("""SELECT v.id AS video_id, v.title, v.year,
        SUBSTR(v.description, 1, 384) AS synopsis, v.mod1_state FROM tb_video v
        WHERE v.deleted = 0 AND v.status = 1 AND v.create_time > :sinceMs
        ORDER BY v.create_time ASC LIMIT :limit""")
    suspend fun getReviewKeys(sinceMs: Long, limit: Int): List<ReviewKeyRow>

    /** 模型没装好时的退路：不筛的「待查几部」就是游标之后的活条目总数 */
    @Query("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1 AND create_time > :sinceMs")
    suspend fun countReviewRows(sinceMs: Long): Int

    /** 拦停分区的一页（拦停＝status=0 且未删；deleted=1 是墓碑，两族不混） */
    @Query("""SELECT v.id AS video_id, v.title, v.year, v.create_time AS createTime,
        IFNULL((SELECT COUNT(*) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS line_count
        FROM tb_video v
        WHERE v.deleted = 0 AND v.status = 0
        ORDER BY v.create_time DESC LIMIT :limit""")
    suspend fun getBlockedRows(limit: Int): List<BlockedRow>

    /** 拦停总数：谓词必须与 getBlockedRows 同口径，否则页脚的总数和列出的那一页会互相打脸 */
    @Query("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0")
    suspend fun countBlockedRows(): Int

    /** 一键复活：只改状态。线路本来就没动，所以放行后立刻能播（T8 Step 1 实测过） */
    @Query("UPDATE tb_video SET status = 1, mod1_state = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0")
    suspend fun releaseBlocked(id: Long, now: Long = System.currentTimeMillis()): Int
}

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

    /** `line_name IS :lineName` 是 SQLite 的 NULL 安全比较：lineName=null 时只命中库里该列也为 NULL 的行。
     *  不能写 `line_name = :lineName`——NULL 与任何值（含 NULL）用 = 比较都不成立
     *
     *  有意**不带** `deleted = 0`（与下面 [setWeight] 相反）：这里是"用户刚在这条线路上播放失败"的单线降权，
     *  写的是权重、不是 deleted 位，碰了墓碑行也不会把它复活；而候选读路径 [getCandidates] 一律 `deleted = 0`，
     *  墓碑行名下的线路本来就进不了选线。加这道过滤只会让"同一部片墓碑行与活行的相对权重"不再连续，
     *  属改行为不属收口径——要收也得先立任务裁。 */
    @Query("UPDATE tb_play_line SET weight = weight + :delta, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND line_name IS :lineName")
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

    /**
     * 清退即清痕迹：墓碑（deleted=1）与拦停（status=0）都算清退态——这两种条目在读路径
     * （getBriefByIds 带 status=1 AND deleted=0）上都显示不出来、也点不回去，进度留着只是脏数据。
     * 活条目的进度一行都不碰。
     */
    @Query("DELETE FROM tb_watch_progress WHERE video_id IN (SELECT id FROM tb_video WHERE deleted = 1 OR status = 0)")
    suspend fun deleteProgressOfPurged(): Int
}

@Dao
interface SourceSiteDao {
    @Query("SELECT * FROM tb_source_site WHERE status = 1 ORDER BY id")
    suspend fun getAllActive(): List<SourceSiteEntity>

    /** 备用源名单：详情页排线路时要按「非备用在前」分两段，源表就十几行，一次读进内存够了 */
    @Query("SELECT id FROM tb_source_site WHERE role = 1")
    suspend fun getBackupIds(): List<Long>

    /**
     * 补种判缺用：全表地址，不按 status 过滤——用户停用过的源行还在（status=0），
     * 按活跃源判缺会把它当"没有"再补一行，等于把用户停用的源复活。大小写/空白归一在调用方做。
     */
    @Query("SELECT api_url FROM tb_source_site")
    suspend fun getAllApiUrls(): List<String>

    /** 站点角色标定用：全表行（含停用行）。标定只改 role 不动 status */
    @Query("SELECT * FROM tb_source_site")
    suspend fun getAll(): List<SourceSiteEntity>

    /** 站点角色标定用：把指定行标为备用源，返回更新行数 */
    @Query("UPDATE tb_source_site SET role = 1 WHERE id IN (:ids)")
    suspend fun markAsBackup(ids: List<Long>): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(sites: List<SourceSiteEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(site: SourceSiteEntity): Long
}

/**
 * 采集水位线的读写。整表就几十行（站×分类），一个源进循环时一次读进内存，不必逐条查。
 */
@Dao
interface SourceCursorDao {
    @Query("SELECT * FROM tb_source_cursor")
    suspend fun getAll(): List<SourceCursorEntity>

    /**
     * 覆盖同一个「站×分类」。
     *
     * 用 REPLACE 而不是 Room 的 @Upsert：UPSERT 语法要 SQLite 3.24，Android 10 自带 3.22、
     * Android 9 自带 3.19，minSdk 又是 21，写成语法错误就等于每次采完一类都抛异常
     * （进度表的同款坑见 WatchProgressDao.reportMonotonic）。这一行只有我们自己会写，
     * 整行覆盖正是想要的语义，没有"只更新部分列"的需求。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cursor: SourceCursorEntity)
}

@Dao
interface TargetDao {
    @Query("SELECT * FROM tb_target_list WHERE status = 1 ORDER BY sort_order ASC LIMIT :limit")
    suspend fun getFeatured(limit: Int): List<TargetVideoEntity>
}
