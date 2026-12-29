package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import com.redtv.tv.DeviceId
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.VideoBriefRow
import com.redtv.tv.core.data.local.WatchProgressEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val TAG = "LocalRepository"

/** 测速节流：同一部 12 小时内不重测（用户口径） */
internal const val SPEED_TEST_INTERVAL_MS = 12 * 60 * 60 * 1000L

/** 与 DeviceId 共用同一个 prefs 文件，键前缀带上 videoId */
internal const val PREF = "redtv"
internal const val SPEED_TESTED_KEY = "line_speed_"

/**
 * 领域仓库的共享底座（P2-1 拆分）：持有数据库/设备号/偏好与统一的 IO+Result 出口，
 * 以及跨域共用的取卡与进度装配辅助。领域仓库继承它，[LocalRepository] 只做 facade 委托。
 */
internal open class RepositorySupport(
    protected val context: Context,
) {
    protected val db by lazy { AppDatabase.getDatabase(context) }
    protected val deviceId by lazy { DeviceId.get(context) }
    protected val prefs by lazy { context.getSharedPreferences(PREF, Context.MODE_PRIVATE) }

    /** 检查数据库是否已初始化（有视频数据） */
    suspend fun isInitialized(): Boolean = withContext(Dispatchers.IO) {
        db.videoDao().countActive() > 0
    }

    /**
     * 数据层统一出口：切 IO 线程、失败转 Result 并留日志。
     * 取消不是失败，必须原样抛出，否则上层协程取消不掉。
     */
    protected suspend fun <T> ioResult(op: String, block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "$op 失败", e)
                Result.failure(e)
            }
        }

    /** 批量取卡片：Room 对空集合会生成非法的 IN ()，先挡掉 */
    protected suspend fun briefByIds(ids: List<Long>): Map<Long, VideoBriefRow> =
        if (ids.isEmpty()) emptyMap() else db.videoDao().getBriefByIds(ids).associateBy { it.id }

    /** 进度行 → 继续观看卡片：一次批量取回，逐条 getById 是 N+1（播放中每 15 秒就发射一次） */
    protected suspend fun toProgressItems(progresses: List<WatchProgressEntity>): List<ProgressItemDto> {
        val videoById = briefByIds(progresses.map { it.videoId })
        return progresses.mapNotNull { progress ->
            videoById[progress.videoId]?.let { video ->
                ProgressItemDto(
                    videoId = video.id,
                    title = video.title,
                    coverUrl = video.coverUrl,
                    category = video.category,
                    episodeIndex = progress.episodeIndex,
                    positionSec = progress.positionSec,
                    durationSec = progress.durationSec,
                    finished = WatchProgressRules.isFinished(
                        episodeIndex = progress.episodeIndex,
                        episodeCount = video.episodeCount,
                        positionSec = progress.positionSec,
                        durationSec = progress.durationSec
                    )
                )
            }
        }
    }

    /** videoId → 判"看完"要用的那三个数；同一条片只有本设备一行进度（UNIQUE(device_id, video_id)） */
    protected fun List<WatchProgressEntity>.watchPointsByVideo():
        Map<Long, WatchProgressRules.WatchPoint> =
        associate { it.videoId to WatchProgressRules.WatchPoint(it.episodeIndex, it.positionSec, it.durationSec) }
}

/** 首页和本地搜索展示同一张片卡。 */
internal fun VideoBriefRow.toDto() = VideoBriefDto(
    id = id, title = title, year = year, category = category,
    coverUrl = coverUrl, episodeCount = episodeCount
)
