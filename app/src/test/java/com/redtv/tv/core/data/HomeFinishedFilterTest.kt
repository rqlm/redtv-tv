package com.redtv.tv.core.data

import com.redtv.tv.core.data.WatchProgressRules.WatchPoint
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Q2「已看完的剧不再出现在首页的最新入库/全部影视里」。
 *
 * 裁定口径：进度行一条不删，只是从这两栏筛出去，设置页「已看完」仍旧全量在。
 * 所以这里钉的是三件容易做错的事——误删没看完的、集数口径取错、"根本没播起来"被当成看完。
 */
class HomeFinishedFilterTest {

    private fun brief(id: Long, episodeCount: Int = 8) =
        VideoBriefDto(id = id, title = "片$id", episodeCount = episodeCount)

    private fun point(episodeIndex: Int, positionSec: Int, durationSec: Int) =
        WatchPoint(episodeIndex = episodeIndex, positionSec = positionSec, durationSec = durationSec)

    @Test
    fun `看完的从列表里剔掉，剩下的保持原有顺序`() {
        val rows = listOf(brief(1), brief(2), brief(3))
        val points = mapOf(2L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))

        assertEquals(
            listOf(brief(1), brief(3)),
            WatchProgressRules.hideFinished(rows, points)
        )
    }

    @Test
    fun `没有进度行的条目一行不动`() {
        val rows = listOf(brief(1), brief(2))

        assertEquals(rows, WatchProgressRules.hideFinished(rows, emptyMap()))
    }

    @Test
    fun `集数口径用卡片自带的集数`() {
        // 源站后来补了集：进度停在第 8 集播完，但卡片现在有 10 集 ⇒ 不算看完，不能剔
        val rows = listOf(brief(1, episodeCount = 10))
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))

        assertEquals(rows, WatchProgressRules.hideFinished(rows, points))
    }

    @Test
    fun `中途退出的一集都没看完的留在首页`() {
        val rows = listOf(brief(1), brief(2))
        val points = mapOf(
            1L to point(episodeIndex = 3, positionSec = 600, durationSec = 600),
            2L to point(episodeIndex = 8, positionSec = 419, durationSec = 600)
        )

        assertEquals(rows, WatchProgressRules.hideFinished(rows, points))
    }

    @Test
    fun `取不到时长时绝不当成看完`() {
        // Media3 拿不到时长会写成 0：0/0 若被当成 100%，误杀的正是"点了就走"的那批
        val rows = listOf(brief(1))
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 0, durationSec = 0))

        assertEquals(rows, WatchProgressRules.hideFinished(rows, points))
    }

    @Test
    fun `末集85%这条线即算看完并剔掉`() {
        val rows = listOf(brief(1, episodeCount = 1), brief(2, episodeCount = 1))
        val points = mapOf(
            1L to point(episodeIndex = 1, positionSec = 850, durationSec = 1000),
            2L to point(episodeIndex = 1, positionSec = 849, durationSec = 1000)
        )

        assertEquals(listOf(brief(2, episodeCount = 1)), WatchProgressRules.hideFinished(rows, points))
    }

    // ---- DEF-Q2B：首页三栏走同一道过滤，缺陷形态正是"某一栏漏过" ----

    private fun home(
        featured: List<VideoBriefDto>,
        latest: List<VideoBriefDto>,
        allVideos: List<VideoBriefDto>
    ) = HomeScreenDto(
        featured = featured,
        latest = latest,
        continueWatch = listOf(ProgressItemDto(videoId = 1, finished = true)),
        allVideos = allVideos
    )

    @Test
    fun `首页三栏一律剔掉看完的那一部`() {
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))
        val dto = home(
            featured = listOf(brief(1), brief(2)),
            latest = listOf(brief(1), brief(2)),
            allVideos = listOf(brief(1), brief(2))
        )

        val filtered = WatchProgressRules.hideFinishedInHome(dto, points)

        assertEquals(listOf(brief(2)), filtered.featured)
        assertEquals(listOf(brief(2)), filtered.latest)
        assertEquals(listOf(brief(2)), filtered.allVideos)
    }

    @Test
    fun `这一道过滤不碰继续观看`() {
        // 继续观看栏按 2026-10-18 裁定要留看完的条目，所以它不能进这条统一过滤
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))
        val dto = home(featured = listOf(brief(1)), latest = listOf(brief(1)), allVideos = listOf(brief(1)))

        val filtered = WatchProgressRules.hideFinishedInHome(dto, points)

        assertEquals(dto.continueWatch, filtered.continueWatch)
    }

    @Test
    fun `轮播栏里看完的那部没了，其余原样`() {
        val finished = brief(2, episodeCount = 4)
        val points = mapOf(2L to point(episodeIndex = 4, positionSec = 340, durationSec = 400))
        val dto = home(
            featured = listOf(brief(1), finished, brief(3)),
            latest = listOf(brief(1)),
            allVideos = listOf(finished)
        )

        val filtered = WatchProgressRules.hideFinishedInHome(dto, points)

        assertEquals(listOf(brief(1), brief(3)), filtered.featured)
        assertEquals(listOf(brief(1)), filtered.latest)
        assertEquals(listOf<VideoBriefDto>(), filtered.allVideos)
    }
}
