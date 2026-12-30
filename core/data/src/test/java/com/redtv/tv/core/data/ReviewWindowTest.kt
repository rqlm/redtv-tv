package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置页内联复查面板的分页窗户（[ReviewWindow]）。
 *
 * 「哪些条目值得人看」已经下沉到 SQL：`getReviewRows` 只回 `mod1_state = 2`（模型判待确认）的行，
 * 所以窗口不再做二次筛选，只负责三件事：多取一行判截断、本页列前 `pageLimit` 条、游标推本页最后一条。
 * 判据本身由 `ReviewSynopsisWiringTest` 的 SQL 谓词守卫钉住。
 */
class ReviewWindowTest {

    private fun row(id: Long, at: Long) = ReviewItemDto(videoId = id, title = "剧$id", collectedAt = at)

    @Test
    fun `本页原样列出前 pageLimit 条`() {
        val rows = listOf(row(1, 100), row(2, 200), row(3, 300))

        val picked = ReviewWindow.pick(rows, pageLimit = 100)

        assertEquals(listOf(1L, 2L, 3L), picked.items.map { it.videoId })
        assertEquals("游标推本页最后一条", ReviewPosition(300L, 3L), picked.scannedUntil)
        assertFalse("三行都装得下，谈不上截断", picked.truncated)
    }

    @Test
    fun `多出来的那一行只判截断，不进本页也不进游标`() {
        val rows = (1L..101L).map { row(it, it * 10L) }

        val picked = ReviewWindow.pick(rows, pageLimit = 100)

        assertEquals(100, picked.items.size)
        assertEquals("第 101 行没人看见，游标不许越过它", ReviewPosition(1000L, 100L), picked.scannedUntil)
        assertTrue("多取到一行就说明后面还有", picked.truncated)
    }

    @Test
    fun `恰好装满一页不算截断`() {
        val rows = (1L..100L).map { row(it, it * 10L) }

        val picked = ReviewWindow.pick(rows, pageLimit = 100)

        assertEquals(100, picked.items.size)
        assertEquals(ReviewPosition(1000L, 100L), picked.scannedUntil)
        assertFalse("没有第 101 行，后面就是没有", picked.truncated)
    }

    @Test
    fun `一行都没读到时不推游标`() {
        val picked = ReviewWindow.pick(emptyList(), pageLimit = 100)

        assertTrue(picked.items.isEmpty())
        assertEquals("没有任何一行被看过，游标一个字都不该动", null, picked.scannedUntil)
        assertFalse(picked.truncated)
    }

    @Test
    fun `同一毫秒以原始窗口的末行 ID 为界`() {
        val picked = ReviewWindow.pick(listOf(row(7, 999), row(9, 999), row(11, 999)), pageLimit = 2)
        assertEquals(ReviewPosition(999, 9), picked.scannedUntil)
        assertTrue(picked.truncated)
    }

    @Test
    fun `查库只多取一行判截断`() {
        assertEquals(3, ReviewWindow.queryLimit(pageLimit = 2))
        assertEquals(101, ReviewWindow.queryLimit(pageLimit = 100))
    }
}
