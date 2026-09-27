package com.redtv.tv.core.spider

import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * 采集让路闸门：正在稳定看片时给播放让路，用户按键/正在缓冲就暂停推进采集。
 * 没人看片（手动触发、后台补采）时不拦，保持原有吞吐。
 */
object PlaybackGate {

    /** 用户按键后保持静默的时长，期间不推进采集 */
    private const val QUIET_MS = 5_000L

    @Volatile
    var watching = false
        private set

    @Volatile
    private var buffering = false

    @Volatile
    private var lastInteraction = 0L

    fun watchStarted() {
        watching = true
        buffering = false
        lastInteraction = 0L
    }

    fun watchStopped() {
        watching = false
        buffering = false
    }

    fun onBuffering(active: Boolean) {
        buffering = active
    }

    fun onInteraction() {
        lastInteraction = SystemClock.elapsedRealtime()
    }

    /** 当前是否可以推进采集 */
    fun quiet(): Boolean =
        !watching || (!buffering && SystemClock.elapsedRealtime() - lastInteraction >= QUIET_MS)

    suspend fun awaitQuiet() {
        while (!quiet()) delay(500)
    }
}
