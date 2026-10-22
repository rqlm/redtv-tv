package com.redtv.tv.feature.home

import com.redtv.tv.core.data.VideoBriefDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 两条横向行（继续观看 / 最新入库）按【下】的落点判据。
 *
 * 设备取证（docs/superpowers/specs/evidence/2026-10-18-q3-q4-focus）：行内卡片高度不等、
 * 下一节的 item 还没被 LazyColumn 组合时，几何【下】会退到**同一行里底边最低的那张**，
 * 用户看到的就是一直走不出这一行。所以【下】由我们自己接管，落点先离线钉死。
 */
class HomeRailFocusTest {

    /** 最新入库栏仍是卡面列表——这一栏只有 24 条，不进分页 */
    private fun videos(count: Int, idBase: Long = 1000L) =
        (0 until count).map { VideoBriefDto(id = idBase + it, title = "片$it") }

    /** 「全部影视」这一栏的入参是目录 id；落点只用"空不空"和"第一条是谁" */
    private fun ids(count: Int, idBase: Long = 1000L) = (0 until count).map { idBase + it }

    @Test
    fun `续播栏按下落到最新入库第一张`() {
        val landing = HomeRailFocus.landing(
            key = "resume-1567",
            latest = videos(3, idBase = 200L),
            catalogIds = ids(9),
            hasOfflineNotice = false,
            hasContinueWatch = true
        )
        assertEquals(RailTarget.Latest, landing?.target)
        assertEquals("latest-200", landing?.focusKey)
    }

    @Test
    fun `最新入库栏按下落到全部影视第一张`() {
        val landing = HomeRailFocus.landing(
            key = "latest-1769",
            latest = videos(3, idBase = 200L),
            catalogIds = ids(9, idBase = 1154L),
            hasOfflineNotice = false,
            hasContinueWatch = true
        )
        assertEquals(RailTarget.Grid, landing?.target)
        assertEquals("grid-1154", landing?.focusKey)
    }

    @Test
    fun `最新入库为空时不接管续播栏的按下`() {
        assertNull(
            HomeRailFocus.landing(
                key = "resume-1567",
                latest = emptyList(),
                catalogIds = ids(9),
                hasOfflineNotice = false,
                hasContinueWatch = true
            )
        )
    }

    @Test
    fun `片库为空时不接管最新入库的按下`() {
        assertNull(
            HomeRailFocus.landing(
                key = "latest-1769",
                latest = videos(3),
                catalogIds = emptyList(),
                hasOfflineNotice = false,
                hasContinueWatch = true
            )
        )
    }

    @Test
    fun `不在横向行里的键一律不接管`() {
        val latest = videos(3, idBase = 200L)
        val all = ids(9)
        listOf(null, "", "banner", "settings", "grid-1000", "backToTop", "resumeX-1").forEach { key ->
            assertNull(
                "$key 不该被接管",
                HomeRailFocus.landing(key, latest, all, hasOfflineNotice = false, hasContinueWatch = true)
            )
        }
    }

    @Test
    fun `落点只认栏前缀不认键上的id`() {
        // 焦点键由 focusMod 现写，格式永远是 resume-<id>；这里钉住"取哪一栏"只看前缀，
        // 键上的 id 即使已随静默刷新失效也不影响落点（落点由目标栏首卡决定）
        val landing = HomeRailFocus.landing(
            key = "resume-",
            latest = videos(2, idBase = 300L),
            catalogIds = ids(8),
            hasOfflineNotice = false,
            hasContinueWatch = true
        )
        assertEquals("latest-300", landing?.focusKey)
    }

    @Test
    fun `网格落点的键只从目录首条来不碰卡面`() {
        // 分页化后这一栏不许为算落点去回表取卡；目录首条是谁，落点就是谁
        val landing = HomeRailFocus.landing(
            key = "latest-999",
            latest = videos(2, idBase = 200L),
            catalogIds = ids(6000, idBase = 1L),
            hasOfflineNotice = false,
            hasContinueWatch = true
        )
        assertEquals(RailTarget.Grid, landing?.target)
        assertEquals("grid-1", landing?.focusKey)
        // 键上的 id 必须能在同一份目录里被 HomeGrid 找回，且就落在第一行
        assertEquals(0, HomeGrid.focusKeyToRowIndex(landing?.focusKey, ids(6000, idBase = 1L)))
    }

    @Test
    fun `断网条与续播栏增减时滚动下标跟着移`() {
        val latest = videos(2, idBase = 200L)
        val all = ids(8)
        // 最新入库之前依次是：可选断网条、标题(恒在)、轮播(恒在)、可选续播栏
        assertEquals(2, scrollOf(hasOfflineNotice = false, hasContinueWatch = false, all = all, latest = latest))
        assertEquals(3, scrollOf(hasOfflineNotice = true, hasContinueWatch = false, all = all, latest = latest))
        assertEquals(3, scrollOf(hasOfflineNotice = false, hasContinueWatch = true, all = all, latest = latest))
        assertEquals(4, scrollOf(hasOfflineNotice = true, hasContinueWatch = true, all = all, latest = latest))
    }

    @Test
    fun `网格落点的滚动下标与HomeGrid同源`() {
        listOf(
            Triple(false, false, 4), Triple(true, false, 5),
            Triple(false, true, 5), Triple(true, true, 6)
        ).forEach { (offline, resume, _) ->
            val landing = HomeRailFocus.landing(
                key = "latest-200",
                latest = videos(2, idBase = 200L),
                catalogIds = ids(8),
                hasOfflineNotice = offline,
                hasContinueWatch = resume
            )
            val headerCount = HomeGrid.headerItemCount(
                HomeHeaderFlags(
                    hasOfflineNotice = offline,
                    hasContinueWatch = resume,
                    hasGrid = true
                )
            )
            // 两个函数不许各算一套：网格首行的 item 下标只能有一个来源
            assertEquals(HomeGrid.rowItemIndex(headerCount, 0), landing?.scrollToItem)
        }
    }

    @Test
    fun `重复id取第一个命中`() {
        val dup = listOf(7L, 8L, 7L)
        val landing = HomeRailFocus.landing(
            key = "latest-8",
            latest = videos(2, idBase = 200L),
            catalogIds = dup,
            hasOfflineNotice = false,
            hasContinueWatch = true
        )
        assertEquals("grid-7", landing?.focusKey)
    }

    @Test
    fun `最新入库栏自己按下的落点必须晚于它本格`() {
        val landing = HomeRailFocus.landing(
            key = "latest-200",
            latest = videos(2, idBase = 200L),
            catalogIds = ids(8),
            hasOfflineNotice = true,
            hasContinueWatch = true
        )
        val latestSlot = HomeGrid.latestItemIndex(hasOfflineNotice = true, hasContinueWatch = true)
        assertEquals(RailTarget.Grid, landing?.target)
        assertTrue(landing!!.scrollToItem > latestSlot)
    }

    @Test
    fun `最新入库格的下标就是它前面那几格之和`() {
        assertEquals(2, HomeGrid.latestItemIndex(hasOfflineNotice = false, hasContinueWatch = false))
        assertEquals(3, HomeGrid.latestItemIndex(hasOfflineNotice = true, hasContinueWatch = false))
        assertEquals(3, HomeGrid.latestItemIndex(hasOfflineNotice = false, hasContinueWatch = true))
        assertEquals(4, HomeGrid.latestItemIndex(hasOfflineNotice = true, hasContinueWatch = true))
    }

    private fun scrollOf(
        hasOfflineNotice: Boolean,
        hasContinueWatch: Boolean,
        all: List<Long>,
        latest: List<VideoBriefDto>
    ): Int? = HomeRailFocus.landing(
        key = "resume-1567",
        latest = latest,
        catalogIds = all,
        hasOfflineNotice = hasOfflineNotice,
        hasContinueWatch = hasContinueWatch
    )?.scrollToItem
}
