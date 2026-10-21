package com.redtv.tv.core.data.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 仅 androidTest 用：直接按 UNIQUE(device_id, video_id) 整行覆盖一条进度。
 *
 * 生产 DAO 不提供这个入口——生产上报必须走 WatchProgressDao.reportMonotonic 的单调守卫，
 * 测试要的却是"某设备某片已有任意进度"的脚手架语义，所以留在测试源集，别混进生产 DAO 的签名。
 * `id` 是自增主键，交给 SQLite 生成。
 */
internal suspend fun AppDatabase.seedProgress(progress: WatchProgressEntity): Unit = withContext(Dispatchers.IO) {
    openHelper.writableDatabase.execSQL(
        "INSERT OR REPLACE INTO tb_watch_progress " +
            "(device_id, video_id, episode_index, position_sec, duration_sec, line_key, update_time) " +
            "VALUES (?,?,?,?,?,?,?)",
        arrayOf(
            progress.deviceId,
            progress.videoId,
            progress.episodeIndex,
            progress.positionSec,
            progress.durationSec,
            progress.lineKey,
            progress.updateTime
        )
    )
}
