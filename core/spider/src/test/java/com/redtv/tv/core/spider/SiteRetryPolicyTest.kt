package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2026-12-18 P3 拆分：[SiteRetryState] 独立单测。
 * 线性退避（base × 连续失败次数，封顶 max）、成功清零。
 */
class SiteRetryPolicyTest {

    private fun state(base: Long = 30_000L, max: Long = 3_600_000L) =
        SiteRetryState(backoffBaseMs = base, backoffMaxMs = max)

    @Test
    fun `首次失败退避一个基数`() {
        val s = state()
        s.recordFailure(now = 1_000L, failureType = "unreachable")
        assertEquals(1, s.consecutiveFailures)
        assertEquals("unreachable", s.lastFailureType)
        assertEquals(31_000L, s.nextRetryAtMs)
    }

    @Test
    fun `连续失败线性累加并封顶上限`() {
        val s = state(base = 30_000L, max = 100_000L)
        s.recordFailure(1_000L, "a")
        s.recordFailure(1_000L, "b")
        assertEquals(2, s.consecutiveFailures)
        assertEquals(61_000L, s.nextRetryAtMs)
        s.recordFailure(1_000L, "c")
        s.recordFailure(1_000L, "d")
        // 第 4 次 30s×4=120s 超过上限 100s → 封顶
        assertEquals(101_000L, s.nextRetryAtMs)
        assertEquals("d", s.lastFailureType)
    }

    @Test
    fun `成功清零计数与冷却`() {
        val s = state()
        s.recordFailure(5_000L, "exception")
        s.reset()
        assertEquals(0, s.consecutiveFailures)
        assertEquals(0L, s.nextRetryAtMs)
        assertNull(s.lastFailureType)
    }
}
