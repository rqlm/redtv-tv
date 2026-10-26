package com.redtv.tv.core.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 开库门闩：换库与片库体检必须早于 Room 的第一次开库，但不必占着主线程等。
 *
 * [com.redtv.tv.ServiceLocator.init] 先 [begin]，把两步丢到 IO 执行；所有开库路径都经过
 * [com.redtv.tv.core.data.local.AppDatabase.getDatabase]，在那里 [await] 一次即可。
 * 默认 READY：没经过 ServiceLocator 的入口（单测、工具）不会被拦。
 */
class LibraryReadiness {

    enum class State { READY, CHECKING, DONE }

    @Volatile
    private var state = State.READY

    @Volatile
    private var latch = CountDownLatch(0)

    /** 只在 READY 时关门；重复调用（或体检已完成后）不会把门闩重新关上 */
    fun begin() {
        synchronized(this) {
            if (state == State.READY) {
                latch = CountDownLatch(1)
                state = State.CHECKING
            }
        }
    }

    fun finish() {
        synchronized(this) {
            if (state == State.CHECKING) state = State.DONE
            latch.countDown()
        }
    }

    /** @return true = 已就绪或等到了；false = 超时仍在检查中 */
    fun await(timeoutMs: Long): Boolean {
        if (state != State.CHECKING) return true
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    companion object {
        /** 15MiB 级的全量 integrity_check 远用不到这个数；超时只可能是设备在坏死，放行也别把开库卡死 */
        const val DEFAULT_TIMEOUT_MS = 30_000L

        val shared = LibraryReadiness()
    }
}
