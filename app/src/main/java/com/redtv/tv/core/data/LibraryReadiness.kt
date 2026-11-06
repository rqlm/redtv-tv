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
         * 首帧对迁移链的等待封顶。这里不是主线程预算（等的人是 viewModelScope 里的协程，
         * ANR 面归 [MAIN_THREAD_AWAIT_MS] 管），它决定的是「新装第一屏看到的是哪一份库」。
         *
         * 旧值 8s 写在 HomeViewModel 里，和实测脱节：v0.4.79 随包库非空，装机首启走的正是
         * 「库非空也要等迁移」这条分支，而实测整段数据初始化 **9,810 ms**（11-02 08:49 新装首启，
         * 首屏 9.90s 里 99% 卡在这段）。8s < 9.81s 就是新装首启 100% 先放行——首帧停在
         * 「红线清退 / 复查清退还没跑完」的画面上，用户点到的卡片可能正好在这一秒被打成墓碑。
         *
         * 取 15s = 实测的 1.53 倍：正常首启（含慢一档的 eMMC 机型）等得到迁移收尾，同时仍
         * 留在「卡死可容忍」的上沿内——真卡死时放行比无限转圈好，下架已有兜底，补拉见下条。
         */
        const val FIRST_LAUNCH_GATE_MS = 15_000L

        /**
         * 超时放行之后、等迁移收尾再补拉一次的封顶。必须是个有限值：迁移永不到达时，
         * 无限 `first { it }` 会留下一个永不恢复的挂起协程，把「首页停在半截库」从瞬时状态
         * 变成长期状态。封顶后照常刷一次画面，至少回到当前库的真实样子。
         */
        const val POST_GATE_AWAIT_MS = 30_000L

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
