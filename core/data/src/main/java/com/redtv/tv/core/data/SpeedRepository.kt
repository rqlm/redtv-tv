package com.redtv.tv.core.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 线路测速选优（P2-1 拆分）：测速节流判定、候选线路取址、测速结果写权。
 */
internal class SpeedRepository(context: android.content.Context) : RepositorySupport(context) {

    /** 同一部 12 小时内不重测：老人来回翻片单，不能每次都把带宽喂给测速。prefs 首读是磁盘活，别卡主线程 */
    suspend fun shouldSpeedTest(videoId: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        withContext(Dispatchers.IO) {
            nowMs - speedPrefs.getLong(SPEED_TESTED_KEY + videoId, 0L) >= SPEED_TEST_INTERVAL_MS
        }

    /** 候选线路各取一个播放地址：优先测用户接下来真会看的那一集（续播点），没有就测最早一集 */
    suspend fun getLineCandidates(videoId: Long): Result<List<LineCandidateDto>> =
        ioResult("getLineCandidates") {
            val episode = db.progressDao().getProgress(deviceId, videoId)?.episodeIndex
                ?: db.playLineDao().minActiveEpisodeIndex(videoId)
            db.playLineDao().getByEpisode(videoId, episode)
                .groupBy { LineKey.format(it.sourceSiteId, it.lineName) }
                .map { (key, rows) -> LineCandidateDto(lineKey = key, playUrl = rows.first().playUrl) }
        }

    /** 名次写进 weight + 记下本轮测速时刻。weight 用绝对值，见 [com.redtv.tv.core.player.LineSpeed] */
    suspend fun applySpeedResult(videoId: Long, weights: Map<String, Int>, testedAtMs: Long): Result<Unit> =
        ioResult("applySpeedResult") {
            weights.forEach { (key, weight) ->
                val parsed = LineKey.parse(key)
                if (parsed == null) {
                    Log.w(TAG, "线路 key 非法，跳过测速写权: $key")
                } else {
                    val (siteId, lineName) = parsed
                    db.playLineDao().setWeight(videoId, siteId, lineName, weight, testedAtMs)
                }
            }
            speedPrefs.edit().putLong(SPEED_TESTED_KEY + videoId, testedAtMs).apply()
            Unit
        }
}
