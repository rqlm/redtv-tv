package com.redtv.tv.core.data

import com.redtv.tv.core.data.local.CatalogKeyRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchProgressRulesTest {

    @Test
    fun `读卡后才下架的条目从各栏消失 已看完的仍保留续播`() {
        val cards = (1L..3L).map { VideoBriefDto(id = it, title = "测试条目$it", episodeCount = 1) }
        val home = HomeScreenDto(cards, cards, listOf(ProgressItemDto(1), ProgressItemDto(2)))
        val point = WatchProgressRules.WatchPoint(1, 100, 100)
        val result = WatchProgressRules.homeWithCatalog(
            home, listOf(CatalogKeyRow(2, 1), CatalogKeyRow(3, 1)), mapOf(2L to point, 4L to point)
        )
        assertEquals(setOf(1L, 4L), result.unavailableIds)
        assertEquals(listOf(cards.last()), result.featured)
        assertEquals(listOf(cards.last()), result.latest)
        assertEquals(listOf(3L), result.catalogIds)
        assertEquals(listOf(2L), result.continueWatch.map { it.videoId })
    }

    @Test
    fun `最后一集看过85%算看完`() {
        assertTrue(WatchProgressRules.isFinished(episodeIndex = 30, episodeCount = 30, positionSec = 2550, durationSec = 3000))
    }

    @Test
    fun `恰好85%这条线算看完`() {
        assertTrue(WatchProgressRules.isFinished(episodeIndex = 1, episodeCount = 1, positionSec = 850, durationSec = 1000))
    }

    @Test
    fun `差一秒不到85%不算看完`() {
        assertFalse(WatchProgressRules.isFinished(episodeIndex = 1, episodeCount = 1, positionSec = 849, durationSec = 1000))
    }

    @Test
    fun `看到100%当然算看完`() {
        assertTrue(WatchProgressRules.isFinished(episodeIndex = 8, episodeCount = 8, positionSec = 600, durationSec = 600))
    }

    @Test
    fun `不是最后一集时进度再深也不算看完`() {
        assertFalse(WatchProgressRules.isFinished(episodeIndex = 7, episodeCount = 8, positionSec = 600, durationSec = 600))
    }

    @Test
    fun `集号超过现有集数仍算最后一集`() {
        // 采集时源站集数变少（塌陷）后，老进度行的集号会大于 MAX(episode_index)，不能因此永远出不去
        assertTrue(WatchProgressRules.isFinished(episodeIndex = 30, episodeCount = 28, positionSec = 600, durationSec = 600))
    }

    @Test
    fun `取不到时长时绝不算看完`() {
        // Media3 的 TIME_UNDEFINED 会被 coerceAtLeast(0) 写成 0，除以它是"根本没播起来"
        assertFalse(WatchProgressRules.isFinished(episodeIndex = 1, episodeCount = 1, positionSec = 0, durationSec = 0))
    }

    @Test
    fun `集数为0时绝不算看完`() {
        // 条目线路全被判死时 episodeCount 也是 0
        assertFalse(WatchProgressRules.isFinished(episodeIndex = 1, episodeCount = 0, positionSec = 600, durationSec = 600))
    }

    @Test
    fun `集号从0起算时不当作最后一集`() {
        assertFalse(WatchProgressRules.isFinished(episodeIndex = 0, episodeCount = 1, positionSec = 600, durationSec = 600))
    }
}
