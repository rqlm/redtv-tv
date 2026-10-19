package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「继续观看」那一栏的裁剪口径（2026-10-18 用户裁定）。
 *
 * 裁定原话：「已看完的剧 可以在继续观看栏显示 只有遵循继续观看的规则就行」，
 * 且明确「保留哪些规则、要不要把徽标改成『已看完 第N集』这二个都不要改」——
 * 所以这一栏只去掉「看完即隐藏」这一步，最近 20 部、扫描窗 60、位次、续播点、徽标文案一律不动。
 */
class ContinueWatchRulesTest {

    private fun item(id: Long, finished: Boolean = false) =
        ProgressItemDto(videoId = id, title = "片$id", finished = finished)

    @Test
    fun `看完的也留在继续观看栏，且不挪位`() {
        val items = listOf(item(1), item(2, finished = true), item(3))

        assertEquals(items, WatchProgressRules.continueWatch(items))
    }

    @Test
    fun `全是看完的也不再清空这一栏`() {
        val items = listOf(item(1, finished = true), item(2, finished = true))

        assertEquals(items, WatchProgressRules.continueWatch(items))
    }

    @Test
    fun `仍然只留最近二十条`() {
        val items = (1L..25L).map { item(it) }

        assertEquals(
            (1L..20L).map { item(it) },
            WatchProgressRules.continueWatch(items)
        )
    }

    @Test
    fun `看完的排在窗口边界内也不会挤掉别条`() {
        // 去掉看完过滤后，第 20 条若是看完的，它占的是自己那一格，不该把第 21 条拽进来
        val items = (1L..21L).map { item(it, finished = it == 20L) }

        assertEquals(items.take(20), WatchProgressRules.continueWatch(items))
    }
}
