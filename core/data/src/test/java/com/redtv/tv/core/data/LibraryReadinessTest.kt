package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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

    // ---- 首帧门闩与实测的对账（P1-1）----
    // 装机首启（随包库非空）走的是 HomeViewModel.awaitLibraryReady() 这条分支，而实测整段
    // 数据初始化 9,810ms（ServiceLocator 阶段耗时，v0.4.79 设备取证）。旧值 8s 恒先放行：
    // 首帧于是停在“含未清退条目”的画面，用户点进去就是“视频不存在”。
    // 这里等的不是主线程（viewModelScope 协程），所以不受 MAIN_THREAD_AWAIT_MS 约束，
    // 但它必须跟实测数值对账——本条断言就是防“常量与实测脱节”再重演。

    @Test
    fun `首帧门闩必须覆盖实测数据初始化耗时并留余量`() {
        val measuredMs = 9_810L   // 设备实测值，非估算：evidence/2026-11-05-shortfix-device 各轮 logcat
        val gate = LibraryReadiness.FIRST_LAUNCH_GATE_MS
        assertTrue(
            "首帧门闩 ${gate}ms 没盖过实测 ${measuredMs}ms，新装首启仍会 100% 走超时降级",
            gate > measuredMs
        )
        assertTrue(
            "首帧门闩 ${gate}ms 对实测 ${measuredMs}ms 余量不足 1.5 倍，慢机型（4 核 A53 + eMMC）会重新掉回降级",
            gate >= measuredMs * 3 / 2
        )
    }

    @Test
    fun `首帧门闩不许无限拉长转圈`() {
        // 抬高门闩的代价是“迁移真卡死时老人对着转圈”，必须封顶：宁可降级放行也不能无限等
        assertTrue(
            "首帧门闩 ${LibraryReadiness.FIRST_LAUNCH_GATE_MS}ms 已超过 20s，卡死场景的转圈不可接受",
            LibraryReadiness.FIRST_LAUNCH_GATE_MS <= 20_000L
        )
    }

    @Test
    fun `超时放行后的补拉必须封顶`() {
        val followUp = LibraryReadiness.POST_GATE_AWAIT_MS
        assertTrue(
            "补拉等待 $followUp ms 不是正数：封顶等于没封，迁移永不到达时会留下无限挂起的协程",
            followUp > 0L
        )
        assertTrue(
            "补拉等待 $followUp ms 超过取库完整超时 ${LibraryReadiness.DEFAULT_TIMEOUT_MS}ms，语义与开库预算不一致",
            followUp <= LibraryReadiness.DEFAULT_TIMEOUT_MS
        )
    }

    /**
     * 门闩只能有一份。上一版的坑就长在“实测在设备日志里、阈值在另一个文件的常量里”
     * 两边各自演化：HomeViewModel 自带 8s，改 LibraryReadiness 约不到它。
     * 现要求首页引用共享常量，不得自带第二份字面量。
     */
    @Test
    fun `首帧门闩只有一个来源首页不许自带第二份`() {
        val vm = (
            listOf(
                "src/main/java/com/redtv/tv/feature/home/HomeViewModel.kt",
                // L4 阶段 C：测试随数据层搬到 :core:data，HomeViewModel 仍在 app 模块
                "../../app/src/main/java/com/redtv/tv/feature/home/HomeViewModel.kt",
                "app/src/main/java/com/redtv/tv/feature/home/HomeViewModel.kt"
            ).map(::File).firstOrNull { it.isFile }
                ?: error("找不到 HomeViewModel.kt，守卫失效（测试须从模块根或仓根跑）")
        ).readText(Charsets.UTF_8)
        assertTrue(
            "HomeViewModel 没引用 LibraryReadiness.FIRST_LAUNCH_GATE_MS：门闩又变成就地字面量，会与实测重新脱节",
            vm.contains("LibraryReadiness.FIRST_LAUNCH_GATE_MS")
        )
        assertFalse(
            "HomeViewModel 里还留着自己的门闩字面量（两份来源必择一漂移）",
            Regex("LIBRARY_GATE_MS\\s*=\\s*\\d").containsMatchIn(vm)
        )
    }
}
