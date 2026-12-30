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
    @ColumnInfo(name = "progress_count")
    val progressCount: Int,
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
    @ColumnInfo(name = "source_name")
    val sourceName: String?,
    val category: String?,
    val synopsis: String?,
    @ColumnInfo(name = "line_count")
    val lineCount: Int
)

/** 回滚清退用：墓碑行连它被打上墓碑那一刻的时间戳，靠它认领同一批软删的线路 */
data class VideoTombstoneRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "update_time")
    val purgedAt: Long
)
