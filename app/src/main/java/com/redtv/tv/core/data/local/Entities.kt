package com.redtv.tv.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * tb_video 映射
 */
@Entity(tableName = "tb_video", indices = [Index(value = ["dedup_key"], unique = true)])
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
    val deleted: Int = 0
)

/**
 * tb_play_line 映射
 */
@Entity(
    tableName = "tb_play_line",
    indices = [
        Index(value = ["video_id", "episode_index"]),
        Index(value = ["source_site_id", "line_name"])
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
    }
}

/**
 * tb_watch_progress 映射
 */
@Entity(
    tableName = "tb_watch_progress",
    indices = [Index(value = ["device_id", "video_id"], unique = true)]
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
@Entity(tableName = "tb_source_site")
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

    @ColumnInfo(name = "create_time")
    val createTime: Long = System.currentTimeMillis()
)

/**
 * tb_target_list 映射（推荐片单）
 */
@Entity(tableName = "tb_target_list")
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
