package com.redtv.tv.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * tb_video 映射
 *
 * 关键热点：
 * - dedup_key：全量采集去重与存量查重最热路径
 * - deleted/status：清退、回滚、首页过滤的高频过滤条件
 * - title/year：标题+年份精确查重、修正、清退回溯
 * - source_site_id/create_time：站点维度统计和按时间分页列表
 */
@Entity(
    tableName = "tb_video",
    indices = [
        Index(value = ["dedup_key"], unique = true),
        Index(value = ["deleted", "status"]),
        Index(value = ["title", "year", "deleted"]),
        Index(value = ["source_site_id", "deleted", "status"]),
        Index(value = ["create_time", "deleted"])
    ]
)
data class VideoEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "year")
    val year: String? = null,

    @ColumnInfo(name = "area")
    val area: String? = null,

    @ColumnInfo(name = "category")
    val category: String? = null,

    @ColumnInfo(name = "cover_url")
    val coverUrl: String? = null,

    @ColumnInfo(name = "description")
    val description: String? = null,

    /** 归一化剧名+年份指纹，多源去重用 */
    @ColumnInfo(name = "dedup_key")
    val dedupKey: String? = null,

    /** 来源站点原始 vod_id */
    @ColumnInfo(name = "remote_vod_id")
    val remoteVodId: String? = null,

    @ColumnInfo(name = "source_site_id")
    val sourceSiteId: Long? = null,

    /** 来源分类名 */
    @ColumnInfo(name = "type_name")
    val typeName: String? = null,

    /** 红色主题 1/0 */
    @ColumnInfo(name = "red_theme")
    val redTheme: Int = 0,

    /** 1上架 0下架 */
    @ColumnInfo(name = "status")
    val status: Int = 1,

    @ColumnInfo(name = "create_time")
    val createTime: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "update_time")
    val updateTime: Long = System.currentTimeMillis(),

    /** 逻辑删除：0正常 1删除 */
    @ColumnInfo(name = "deleted")
    val deleted: Int = 0,

    /** MOD-1C 三态：1 符合 / 2 待确认（已入库但不进目录）/ 0 不符合（与 status=0 同批进拦停分区） */
    @ColumnInfo(name = "mod1_state", defaultValue = "1")
    val mod1State: Int = 1
)

/**
 * tb_play_line 映射
 *
 * 关键热点：
 * - video_id + episode_index：按视频查每集索引
 * - video_id + source_site_id + line_name + deleted：采集幂等写、线路去重
 * - video_id + deleted：首页/详情页活线路判断、集数口径修复
 */
@Entity(
    tableName = "tb_play_line",
    indices = [
        Index(value = ["video_id", "deleted", "episode_index"]),
        Index(value = ["video_id", "source_site_id", "line_name", "deleted", "episode_index"]),
        Index(value = ["source_site_id", "line_name", "deleted"])
    ]
)
data class PlayLineEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "video_id")
    val videoId: Long,

    @ColumnInfo(name = "source_site_id")
    val sourceSiteId: Long,

    @ColumnInfo(name = "line_name")
    val lineName: String? = null,

    @ColumnInfo(name = "episode_index")
    val episodeIndex: Int,

    @ColumnInfo(name = "episode_name")
    val episodeName: String? = null,

    @ColumnInfo(name = "play_url")
    val playUrl: String,

    /** 线路权重，探活后动态调整 */
    @ColumnInfo(name = "weight")
    val weight: Int = 0,

    @ColumnInfo(name = "create_time")
    val createTime: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "update_time")
    val updateTime: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "deleted")
    val deleted: Int = 0
) {
    companion object {
        const val WEIGHT_DECAY = 25

        /** 证书不可信哨兵：低于任何名次权重与多次失败衰减，恢复时按 <= 该值精确回滚 */
        const val CERT_WEIGHT = -100_000
    }
}

/**
 * tb_watch_progress 映射
 */
@Entity(
    tableName = "tb_watch_progress",
    indices = [
        Index(value = ["device_id", "video_id"], unique = true),
        Index(value = ["device_id", "update_time"])
    ]
)
data class WatchProgressEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "device_id")
    val deviceId: String,

    @ColumnInfo(name = "video_id")
    val videoId: Long,

    @ColumnInfo(name = "episode_index")
    val episodeIndex: Int = 0,

    @ColumnInfo(name = "position_sec")
    val positionSec: Int = 0,

    @ColumnInfo(name = "duration_sec")
    val durationSec: Int = 0,

    /** 上次播放的线路 key（sourceSiteId#lineName） */
    @ColumnInfo(name = "line_key")
    val lineKey: String? = null,

    @ColumnInfo(name = "update_time")
    val updateTime: Long = System.currentTimeMillis()
)

/**
 * tb_source_site 映射（CMS 订阅源配置）
 */
@Entity(
    tableName = "tb_source_site",
    indices = [
        Index(value = ["status", "api_url"]),
        Index(value = ["status", "create_time"])
    ]
)
data class SourceSiteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "name")
    val name: String,

    @ColumnInfo(name = "api_url")
    val apiUrl: String,

    @ColumnInfo(name = "type")
    val type: Int = 0, // 0=maccms, 1=tvgui

    @ColumnInfo(name = "status")
    val status: Int = 1, // 1启用 0禁用

    /**
     * 0=主源或独立源，1=备用源。备用源的线路只在这部片没有非备用线路时才顶上
     * （取片线路的两段排序在 PlayLineDao，见 DEEP-1/主备裁定）。
     */
    @ColumnInfo(name = "role", defaultValue = "0")
    val role: Int = 0,

    @ColumnInfo(name = "create_time")
    val createTime: Long = System.currentTimeMillis()
)

/**
 * tb_target_list 映射（推荐片单）
 */
@Entity(
    tableName = "tb_target_list",
    indices = [
        Index(value = ["status", "sort_order"]),
        Index(value = ["video_id", "status"])
    ]
)
data class TargetVideoEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "video_id")
    val videoId: Long,

    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,

    @ColumnInfo(name = "status")
    val status: Int = 1,

    @ColumnInfo(name = "create_time")
    val createTime: Long = System.currentTimeMillis()
)

/**
 * 采集水位线：一个「站×分类」一行，记住这一类已经铺到哪里（见 core.spider.Watermark）。
 *
 * 记的是时间不是页号：实测 15 站的列表严格按 `vod_time` 倒序，源站插一条新片就把整列往下推，
 * "第 37 页采过了"第二天指向的是另一批内容，头部新片会永久漏采。
 */
@Entity(tableName = "tb_source_cursor", primaryKeys = ["site_id", "type_id"])
data class SourceCursorEntity(
    @ColumnInfo(name = "site_id") val siteId: Long,

    /** 源站分类编号；全站最新混排是 0（见 CategoryScope.SITE_FEED_TYPE_ID） */
    @ColumnInfo(name = "type_id") val typeId: Int,

    /** 源站分类名。typeId 只是编号，可能被改挂到别的分类上；名字不同就重铺 */
    @ColumnInfo(name = "category_name") val categoryName: String,

    /** 已覆盖到的最新一条的源站时间（epoch millis） */
    @ColumnInfo(name = "newest_ms") val newestMs: Long,

    /** 1=整类已按接口自报深度铺到底，0=深度还没铺完，下一段接着铺 */
    @ColumnInfo(name = "deep_done") val deepDone: Int,

    /** 上一次铺这一类的时刻，只供排查「这一类多久没动过」，不参与采集排序 */
    @ColumnInfo(name = "update_time") val updateTime: Long = System.currentTimeMillis()
)
