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

        /**
         * 主线程取库的等待封顶。门闩保护的这段（待恢复换库 + 体检）在慢设备上能跑到秒级，
         * 而 Android 输入事件 5s 无响应即弹 ANR——所以主线程不许按 30s 等。
         * 取 2s：实测二次冷启整段数据初始化 476–721ms，正常路径下这个预算根本用不完；
         * 用满了就直接放行，语义与 30s 超时完全一致（本来也是超时放行），只是把主线程
         * 最坏阻塞从 30s 压到 2s，留出 2.5 倍余量在 ANR 线内。
         */
        const val MAIN_THREAD_AWAIT_MS = 2_000L

        /**
         * 按调用线程选等待预算：后台等满（多等没有 ANR 代价，而「等完再开库」才是想要的语义），
         * 主线程只等封顶值。调用方把自己的线程判断交给它，这里不读 [android.os.Looper]，
         * 以便纯函数形式可在 JVM 单测里直接断言。
         */
        fun awaitBudgetMs(onMainThread: Boolean): Long =
            if (onMainThread) MAIN_THREAD_AWAIT_MS else DEFAULT_TIMEOUT_MS

        val shared = LibraryReadiness()
    }
}
