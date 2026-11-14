package com.redtv.tv.core.spider

import android.os.SystemClock
import com.redtv.tv.core.data.PlaybackPort
import kotlinx.coroutines.delay

/**
 * 采集让路闸门：正在稳定看片时给播放让路，用户按键/正在缓冲就暂停推进采集。
 * 没人看片（手动触发、后台补采）时不拦，保持原有吞吐。
 *
 * 实现 [PlaybackPort]：播放页只认 `core:data` 的端口，不再直接引用本 object（AR-03）。
 */
object PlaybackGate : PlaybackPort {

    /** 用户按键后保持静默的时长，期间不推进采集 */
    private const val QUIET_MS = 5_000L

    @Volatile
    var watching = false
        private set

    @Volatile
    private var buffering = false

    @Volatile
    private var lastInteraction = 0L

    override fun watchStarted() {
        watching = true
        buffering = false
        lastInteraction = 0L
    }

    override fun watchStopped() {
        watching = false
        buffering = false
    }

    override fun onBuffering(active: Boolean) {
        buffering = active
    }

    override fun onInteraction() {
        lastInteraction = SystemClock.elapsedRealtime()
    }

    /** 当前是否可以推进采集 */
    fun quiet(): Boolean =
        !watching || (!buffering && SystemClock.elapsedRealtime() - lastInteraction >= QUIET_MS)

    suspend fun awaitQuiet() {
        while (!quiet()) delay(500)
    }
}
