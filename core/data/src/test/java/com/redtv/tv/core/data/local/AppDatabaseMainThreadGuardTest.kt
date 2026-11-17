package com.redtv.tv.core.data.local

import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * P2-5：主线程取库的机器级线程证据。
 *
 * 三个 lazy/provider 取库点（RepositorySupport / CollectorService / TargetBackfillService）
 * 的首次触碰线程取决于调用方，源码级守卫无法静态证明。这里给 [AppDatabase.getDatabase] 加
 * debug 线程断言：debug 构建下主线程取库直接抛，把潜在 ANR 变成当场可见的失败；release
 * 保留 2s 封顶 + warning，行为不变。本测试锁定断言逻辑本身（纯函数，可 JVM 直接测）。
 */
class AppDatabaseMainThreadGuardTest {

    @Test
    fun `主线程且 debug 时取库断言必须抛`() {
        assertThrows(IllegalStateException::class.java) {
            AppDatabase.assertNotOnMainThread(onMainThread = true, debug = true)
        }
    }

    @Test
    fun `主线程但 release 时放行（保留 2s 封顶）`() {
        assertNull("release 下主线程取库应放行，不抛",
            runCatching { AppDatabase.assertNotOnMainThread(onMainThread = true, debug = false) }.exceptionOrNull()
        )
    }

    @Test
    fun `非主线程时不拦`() {
        assertNull("IO 线程取库不应被拦",
            runCatching { AppDatabase.assertNotOnMainThread(onMainThread = false, debug = true) }.exceptionOrNull()
        )
    }
}