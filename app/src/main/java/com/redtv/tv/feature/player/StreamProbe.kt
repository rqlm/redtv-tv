package com.redtv.tv.feature.player

import android.os.SystemClock
import android.util.Log
import com.redtv.tv.core.util.HttpClient
import com.redtv.tv.core.util.LogSafe

/**
 * 起播前的类型探测编排。三条规矩：
 * ① 后缀能定类型就一次网络都不发（预置库 86.15% 走这条）；
 * ② 定不了才探，且探测有自己的独立预算 4s，不许再顺走整条线路的预算；
 * ③ 探测全失败时保守按 HLS，并留一行日志——这是改前就有的兜底口径（FLOW-4）。
 */
internal class StreamProbe(
    private val probe: suspend (String) -> String? = { HttpClient.probeContentType(it) },
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {

    /** 定型结果 + 这次探测花了多久、发了几次（埋点与设备轮判据都读这三个数） */
    internal class Kind(val kind: StreamKind, val probeMs: Long, val attempts: Int)

    suspend fun kind(url: String): Kind {
        val decided = PlayStartBudget.kindFromUrl(url)
        if (decided != StreamKind.UNKNOWN) return Kind(decided, 0L, 0)

        val startMs = clock()
        var attempts = 0
        var lastError: Exception? = null
        while (PlayStartBudget.probeAttemptsLeft(clock() - startMs, attempts) > 0) {
            attempts++
            try {
                val contentType = probe(url)
                val hls = PlayStartBudget.hlsFromContentType(contentType)
                return Kind(if (hls) StreamKind.HLS else StreamKind.PROGRESSIVE, clock() - startMs, attempts)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastError = e
            }
        }
        Log.w(TAG, "起播探测 ${attempts} 次未获响应头，保守按 HLS: ${LogSafe.message(lastError?.message)}")
        return Kind(StreamKind.HLS, clock() - startMs, attempts)
    }

    private companion object {
        const val TAG = "PlayStart"
    }
}
