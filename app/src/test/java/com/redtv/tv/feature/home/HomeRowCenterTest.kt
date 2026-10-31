package com.redtv.tv.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「焦点走到哪一行，就把那一行滚到屏幕竖直中间」（用户 2026-10-31 需求③）。
 *
 * 首页整页是一个 LazyColumn，居中量只有从 layoutInfo 现取才准，所以这里只把两件事抽成纯函数离线钉住：
 * ①焦点键 → 那一行对应的 LazyColumn item key（页头项必须豁免）；
 * ②已知行的偏移/高度与视口高度 → 该滚多少像素。
 * 真滚动的落地效果（每轮×机型×落地数）在设备轮判。
 */
class HomeRowCenterTest {

    /** 目录位次：id 11~15 在第 0 行，16~20 在第 1 行（COLUMNS=5 由 HomeGrid 权威定义） */
    private val ids = listOf(11L, 12L, 13L, 14L, 15L, 16L, 17L)

    @Test
    fun `继续观看栏的卡对应续播那一格`() {
        assertEquals(
            HomeRowCenter.ITEM_CONTINUE_WATCH,
            HomeRowCenter.itemKeyFor(HomeRailFocus.RESUME_PREFIX + "12", ids)
        )
    }

    @Test
    fun `最新入库栏的卡对应最新那一格`() {
        assertEquals(
            HomeRowCenter.ITEM_LATEST,
            HomeRowCenter.itemKeyFor(HomeRailFocus.LATEST_PREFIX + "99", ids)
        )
    }

    @Test
    fun `网格卡对应它自己那一行`() {
        assertEquals("gridrow-0", HomeRowCenter.itemKeyFor(HomeGrid.GRID_PREFIX + "12", ids))
        assertEquals("gridrow-1", HomeRowCenter.itemKeyFor(HomeGrid.GRID_PREFIX + "16", ids))
        // 末行不满 5 张也算同一行
        assertEquals("gridrow-1", HomeRowCenter.itemKeyFor(HomeGrid.GRID_PREFIX + "17", ids))
    }

    @Test
    fun `页头的轮播与标题和设置不参与居中`() {
        // 需求③原文把「首页滚动海报墙」排除在外：轮播自己横向滚，不该被竖直居中顶位
        assertNull(HomeRowCenter.itemKeyFor("banner", ids))
        assertNull(HomeRowCenter.itemKeyFor("settings", ids))
        assertNull(HomeRowCenter.itemKeyFor("title", ids))
        assertNull(HomeRowCenter.itemKeyFor(null, ids))
    }

    @Test
    fun `网格键失效时不猜行号`() {
        // 静默刷新后这张卡已不在目录里：宁可不动，也不把用户正看的视口硬滚一次
        assertNull(HomeRowCenter.itemKeyFor(HomeGrid.GRID_PREFIX + "999", ids))
        assertNull(HomeRowCenter.itemKeyFor(HomeGrid.GRID_PREFIX + "abc", ids))
    }

    @Test
    fun `居中位移量把行心对到视口心`() {
        // 行顶在视口顶部、行高 300、视口 1080 → 行心 150 对 540，得往回滚 390
        assertEquals(-390, HomeRowCenter.scrollDelta(itemOffset = 0, itemSize = 300, viewportSize = 1080))
        // 已经在中间 → 不动（同栏内左右走位每次都落到这里，不许反复抖页面）
        assertEquals(0, HomeRowCenter.scrollDelta(itemOffset = 390, itemSize = 300, viewportSize = 1080))
        // 行在下半屏 → 往前滚，把行抬到中间
        assertEquals(210, HomeRowCenter.scrollDelta(itemOffset = 600, itemSize = 300, viewportSize = 1080))
    }

    @Test
    fun `行比视口还高时贴顶而不是居中`() {
        // 居中会把行的上下两头都推出屏幕；贴顶保住开头，用户自己按【下】往下读
        assertEquals(120, HomeRowCenter.scrollDelta(itemOffset = 120, itemSize = 1500, viewportSize = 1080))
        // 已经滚过顶的行（offset 为负）也按贴顶算，别把内容推回视口外
        assertEquals(-80, HomeRowCenter.scrollDelta(itemOffset = -80, itemSize = 1500, viewportSize = 1080))
    }

    @Test
    fun `没布局好时返回不动`() {
        assertNull(HomeRowCenter.scrollDelta(itemOffset = 0, itemSize = 300, viewportSize = 0))
        assertNull(HomeRowCenter.scrollDelta(itemOffset = 0, itemSize = 0, viewportSize = 1080))
    }
}
