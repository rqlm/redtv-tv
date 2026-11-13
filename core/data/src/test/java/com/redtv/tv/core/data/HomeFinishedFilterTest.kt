package com.redtv.tv.core.data

import com.redtv.tv.core.data.WatchProgressRules.WatchPoint
import com.redtv.tv.core.data.local.CatalogKeyRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // ---- 分页改造后过滤发生在"取目录键"那一步：键投影不是 VideoBriefDto，判据仍只准有一份 ----

    private fun key(id: Long, episodeCount: Int) = CatalogKeyRow(id = id, episodeCount = episodeCount)

    /**
     * 逐格扫一遍判据面：集数 0/1/8/10 × 集号 0/1/8/30 × 位置比例 0%/69%/84%/85%/100%。
     * 两种行类型（卡面 DTO 与目录键）在同一格上必须同真同假——
     * 只要有人为键另写一遍判据（或把 85% 下推成 SQL 里的常量），这里就会出现分歧格。
     */
    @Test
    fun `目录键与卡面走同一条看完判据 逐格同真同假`() {
        val episodeCounts = listOf(0, 1, 8, 10)
        val episodeIndexes = listOf(0, 1, 8, 30)
        val ratios = listOf(0, 69, 84, 85, 100)

        var compared = 0
        var removed = 0
        for (episodes in episodeCounts) {
            for (index in episodeIndexes) {
                for (ratio in ratios) {
                    val points = mapOf(
                        7L to point(episodeIndex = index, positionSec = 600 * ratio, durationSec = 600 * 100)
                    )
                    val keptBrief = WatchProgressRules.hideFinished(listOf(brief(7, episodes)), points)
                    val keptKey = WatchProgressRules.hideFinishedBy(
                        listOf(key(7, episodes)), points, { it.id }, { it.episodeCount }
                    )
                    compared++
                    if (keptBrief.isEmpty()) removed++
                    assertEquals(
                        "分歧格：集数=$episodes 集号=$index 位置=$ratio%",
                        keptBrief.map { it.id },
                        keptKey.map { it.id }
                    )
                }
            }
        }
        // 网格本身也得有牙：格子数变了说明有人悄悄收窄了扫描面
        assertEquals(80, compared)
        // 判据面必须两种结局都扫到：全是"没看完"的话，上面那条同真同假就是空转的假绿
        assertTrue("网格里一格都没判成看完，判据面失效", removed > 0)
        assertTrue("网格里一格都没留住，判据面失效", removed < compared)
    }

    @Test
    fun `目录键这一栏也是只剔看完的 顺序与其余条目不动`() {
        val keys = listOf(key(1, 8), key(2, 8), key(3, 8))
        val points = mapOf(2L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))

        assertEquals(
            listOf(1L, 3L),
            WatchProgressRules.hideFinishedBy(keys, points, { it.id }, { it.episodeCount }).map { it.id }
        )
    }

    // ---- DEF-Q2B：三栏过同一道看完过滤，缺陷形态正是"某一栏漏过" ----
    // 分页改造后有两个入口：轮播/最新入库在 DTO 上过（hideFinishedInHome），
    // 「全部影视」在取目录键那一步就过完了（catalogIdsOf），进 DTO 时已经是滤净的 id 列表。

    private fun home(
        featured: List<VideoBriefDto>,
        latest: List<VideoBriefDto>,
        catalogIds: List<Long> = emptyList()
    ) = HomeScreenDto(
        featured = featured,
        latest = latest,
        continueWatch = listOf(ProgressItemDto(videoId = 1, finished = true)),
        catalogIds = catalogIds
    )

    @Test
    fun `轮播与最新入库剔掉看完的那一部`() {
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))
        val dto = home(
            featured = listOf(brief(1), brief(2)),
            latest = listOf(brief(1), brief(2))
        )

        val filtered = WatchProgressRules.hideFinishedInHome(dto, points)

        assertEquals(listOf(brief(2)), filtered.featured)
        assertEquals(listOf(brief(2)), filtered.latest)
    }

    @Test
    fun `目录栏的看完过滤发生在取键那一步`() {
        // hideFinishedInHome 不再碰目录（那一栏进 DTO 前就滤完了），这里钉住目录入口自己那条判据
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))
        val keys = listOf(key(1, 8), key(2, 8))

        assertEquals(listOf(2L), WatchProgressRules.catalogIdsOf(keys, points))
    }

    @Test
    fun `这一道过滤不碰继续观看也不碰目录`() {
        // 继续观看栏按 2026-10-18 裁定要留看完的条目；目录已在取键处滤过，这里再碰一次就是二次过滤
        val points = mapOf(1L to point(episodeIndex = 8, positionSec = 600, durationSec = 600))
        val dto = home(
            featured = listOf(brief(1)),
            latest = listOf(brief(1)),
            catalogIds = listOf(1L)
        )

        val filtered = WatchProgressRules.hideFinishedInHome(dto, points)

        assertEquals(dto.continueWatch, filtered.continueWatch)
        assertEquals(dto.catalogIds, filtered.catalogIds)
    }

    @Test
    fun `轮播栏里看完的那部没了，其余原样`() {
        val finished = brief(2, episodeCount = 4)
        val points = mapOf(2L to point(episodeIndex = 4, positionSec = 340, durationSec = 400))
        val dto = home(
            featured = listOf(brief(1), finished, brief(3)),
            latest = listOf(brief(1))
        )

        val filtered = WatchProgressRules.hideFinishedInHome(dto, points)

        assertEquals(listOf(brief(1), brief(3)), filtered.featured)
        assertEquals(listOf(brief(1)), filtered.latest)
    }
}
