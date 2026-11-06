package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LibraryReadinessTest {

    @Test
    fun `未经过 begin 时直接放行`() {
        val gate = LibraryReadiness()
        assertTrue(gate.await(0))
    }

    @Test
    fun `begin 后等待直到 finish`() {
        val gate = LibraryReadiness()
        gate.begin()
        val started = CountDownLatch(1)
        val result = AtomicBoolean(false)
        val worker = Thread {
            started.countDown()
            result.set(gate.await(5_000))
        }
        worker.start()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        Thread.sleep(80)
        assertFalse("finish 之前不该放行", result.get())
        gate.finish()
        worker.join(2_000)
        assertTrue("finish 之后必须放行", result.get())
    }

    @Test
    fun `检查超时返回 false`() {
        val gate = LibraryReadiness()
        gate.begin()
        assertFalse(gate.await(20))
    }

    @Test
    fun `finish 幂等且之后放行`() {
        val gate = LibraryReadiness()
        gate.begin()
        gate.finish()
        gate.finish()
        assertTrue(gate.await(0))
    }

    @Test
    fun `finish 之后 begin 不会重新关门`() {
        val gate = LibraryReadiness()
        gate.begin()
        gate.finish()
        gate.begin()
        assertTrue(gate.await(0))
    }

    // ---- 主线程阻塞预算（ANR 面）----
    // 门闩本身不区分调用线程，区分的是「愿意等多久」。Android 输入事件 5s 无响应即 ANR，
    // 而主线程取库的真实成本是整段换库 + integrity_check，慢设备上会顶穿这个数。

    @Test
    fun `主线程等待预算必须低于 ANR 线`() {
        assertTrue(
            "主线程预算 ${LibraryReadiness.MAIN_THREAD_AWAIT_MS}ms 已到或越过 5s ANR 线",
            LibraryReadiness.MAIN_THREAD_AWAIT_MS < 5_000L
        )
    }

    @Test
    fun `后台取库沿用完整超时不误伤慢设备`() {
        // 后台多等没有 ANR 代价，而「等满再开库」才是想要的语义；收敛它会白白增加开库踩到半截换库的概率
        assertEquals(LibraryReadiness.DEFAULT_TIMEOUT_MS, LibraryReadiness.awaitBudgetMs(onMainThread = false))
    }

    @Test
    fun `主线程预算严格小于后台预算`() {
        assertTrue(
            "主线程没拿到更小的预算，ANR 保护等于没做",
            LibraryReadiness.awaitBudgetMs(onMainThread = true) <
                LibraryReadiness.awaitBudgetMs(onMainThread = false)
        )
    }

    @Test
    fun `门闩未开时主线程按预算及时返回不无限等`() {
        val gate = LibraryReadiness()
        gate.begin()
        val started = System.currentTimeMillis()
        assertFalse(gate.await(LibraryReadiness.awaitBudgetMs(onMainThread = true)))
        val spent = System.currentTimeMillis() - started
        assertTrue("主线程实际阻塞 ${spent}ms，已超出 ANR 线", spent < 5_000L)
    }
}
