package com.redtv.tv.core.data

import android.util.Log
import com.redtv.tv.core.data.local.PlayLineEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * 进度上报与继续观看（P2-1 拆分）：进度落库、线路失败降权、继续观看实时流、已看完列表。
 */
internal class ProgressRepository(context: android.content.Context) : RepositorySupport(context) {

    /** reportAtMs 由调用方在上报那一刻取（默认值在同步调用点求值，不进协程），用于 DAO 的单调守卫 */
    suspend fun reportProgress(
        videoId: Long,
        episodeIndex: Int,
        positionSec: Int,
        durationSec: Int,
        lineKey: String?,
        reportAtMs: Long = System.currentTimeMillis()
    ): Result<Unit> = ioResult("reportProgress") {
        db.progressDao().reportMonotonic(
            deviceId = deviceId,
            videoId = videoId,
            episodeIndex = episodeIndex,
            positionSec = positionSec,
            durationSec = durationSec,
            lineKey = lineKey,
            updateTime = reportAtMs
        )
    }

    /** 线路失败反馈（本地降权） */
    suspend fun reportLineFail(videoId: Long, lineKey: String, certRejected: Boolean = false): Result<Unit> =
        ioResult("reportLineFail") {
            val parsed = LineKey.parse(lineKey)
            if (parsed == null) {
                Log.w(TAG, "线路 key 非法，跳过降权: $lineKey")
            } else {
                val (siteId, lineName) = parsed
                if (certRejected) {
                    // 证书不可信是"这台主机当前所有人都不该走"，写绝对值才能盖掉此前测速给的名次；
                    // 下次测速/恢复探测会重新给分
                    db.playLineDao().setWeight(
                        videoId = videoId,
                        siteId = siteId,
                        lineName = lineName,
                        weight = PlayLineEntity.CERT_WEIGHT
                    )
                } else {
                    db.playLineDao().updateWeight(
                        videoId = videoId,
                        siteId = siteId,
                        lineName = lineName,
                        delta = -PlayLineEntity.WEIGHT_DECAY
                    )
                }
            }
            Unit
        }

    /**
     * 整条链都要 flowOn(IO)：map 里的 toProgressItems 还要回库查卡片，而 map 默认跑在收集端
     * （HomeViewModel 的 Main）；进度每 15 秒写一次，等于播放期间反复在主线程读库。
     * 建流本身也放进 flow{} 里延后求值，否则 deviceId 的 SharedPreferences 首读会卡在 Main。
     */
    fun getContinueWatchFlow(): Flow<List<ProgressItemDto>> =
        flow {
            emitAll(
                db.progressDao().getRecentFlow(deviceId, WatchProgressRules.CONTINUE_WATCH_SCAN)
                    .map { WatchProgressRules.continueWatch(toProgressItems(it)) }
            )
        }.flowOn(Dispatchers.IO)

    /** 设置页「已看完」：进度行不删，看完的只是从首页挪到这里，所以这里要扫全量而不是最近若干条 */
    suspend fun getFinishedWatch(): Result<List<ProgressItemDto>> = ioResult("getFinishedWatch") {
        toProgressItems(db.progressDao().getAllForDevice(deviceId)).filter { it.finished }
    }
}