package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageWindowTest {

    @Test
    fun `国产剧族的深度跟接口自报的 pagecount 走`() {
        // 樱花站「国产剧」实测 pagecount=2089，原来的 200 页闸正好卡在内容中间
        assertEquals(2089, PageWindow.pageLimit(typeId = 13, pageCount = 2089))
        assertEquals(1, PageWindow.pageLimit(typeId = 13, pageCount = 1))
    }

    @Test
    fun `乱报的天文数字由硬保险收住`() {
        assertEquals(PageWindow.HARD_PAGE_CAP, PageWindow.pageLimit(typeId = 13, pageCount = 1_000_000_000))
        assertEquals(5000, PageWindow.HARD_PAGE_CAP)
    }

    @Test
    fun `全站混排维持 200 页不随族一起放开`() {
        // 用户裁定：族放开到底，但全站最新混排这条今天唯一在跑的路保持 200 页
        assertEquals(200, PageWindow.SITE_FEED_PAGES)
        assertEquals(200, PageWindow.pageLimit(typeId = CategoryScope.SITE_FEED_TYPE_ID, pageCount = 2089))
        assertEquals(150, PageWindow.pageLimit(typeId = CategoryScope.SITE_FEED_TYPE_ID, pageCount = 150))
    }

    @Test
    fun `接口自报零页就是空的_一页都不许多要`() {
        // 实测 19 站里 战争片 的 pagecount 全是 0，父类「电视剧/连续剧」14/19 站也是 0。
        // 未知深度按硬保险去铺，等于对这些空分类连打几千次注定为空的请求
        assertEquals(0, PageWindow.pageLimit(typeId = 13, pageCount = 0))
        assertEquals(0, PageWindow.pageLimit(typeId = CategoryScope.SITE_FEED_TYPE_ID, pageCount = 0))
    }

    @Test
    fun `接口没报总页数时按未知深度铺到硬保险`() {
        // pagecount 字段整个缺失（-1）与自报 0 页是两件事：前者可能有内容只是没说
        assertEquals(PageWindow.HARD_PAGE_CAP, PageWindow.pageLimit(typeId = 13, pageCount = -1))
        assertEquals(PageWindow.SITE_FEED_PAGES, PageWindow.pageLimit(typeId = CategoryScope.SITE_FEED_TYPE_ID, pageCount = -1))
    }

    @Test
    fun `族里自然采到接口说的最后一页不算截断`() {
        assertFalse(PageWindow.hitCap(typeId = 13, finishedPage = 30, pageCount = 30))
        assertFalse(PageWindow.hitCap(typeId = 13, finishedPage = 2089, pageCount = 2089))
        assertFalse(PageWindow.hitCap(typeId = 13, finishedPage = 600, pageCount = 2089))
    }

    @Test
    fun `混排仍然只跑到 200 页时如实报截断`() {
        assertTrue(PageWindow.hitCap(typeId = CategoryScope.SITE_FEED_TYPE_ID, finishedPage = 200, pageCount = 260))
        assertFalse(PageWindow.hitCap(typeId = CategoryScope.SITE_FEED_TYPE_ID, finishedPage = 199, pageCount = 260))
        assertFalse(PageWindow.hitCap(typeId = CategoryScope.SITE_FEED_TYPE_ID, finishedPage = 200, pageCount = 200))
    }

    @Test
    fun `撞到硬保险才叫截断_乱报的大数不能反过来把采完的说成没采完`() {
        assertTrue(PageWindow.hitCap(typeId = 13, finishedPage = 5000, pageCount = 999_999))
        assertFalse(PageWindow.hitCap(typeId = 13, finishedPage = 4999, pageCount = 999_999))
        // 接口没报深度（-1）时，只有真跑到硬保险那一站才算被闸收住
        assertTrue(PageWindow.hitCap(typeId = 13, finishedPage = 5000, pageCount = -1))
        assertFalse(PageWindow.hitCap(typeId = 13, finishedPage = 1, pageCount = -1))
    }

    @Test
    fun `空分类不收截断的账`() {
        // 自报 0 页的分类不会再要第二页，把"这个分类本来就是空的"报成"我们卡住了"会把根因指错地方
        assertFalse(PageWindow.hitCap(typeId = 13, finishedPage = 0, pageCount = 0))
        assertFalse(PageWindow.hitCap(typeId = CategoryScope.SITE_FEED_TYPE_ID, finishedPage = 0, pageCount = 0))
    }

    @Test
    fun `没有时间基准的族分类退回头部窗口不按pagecount铺`() {
        // 水位线抬不起来（源不给 vod_time）就判不了"什么是新的"，增量档永远收不了手：
        // 这时照接口深度铺等于每轮把几千页重翻一遍。回落到今天那 200 页头部窗口
        assertEquals(200, PageWindow.headWindow(typeId = 13, pageCount = 2089))
        assertEquals(200, PageWindow.headWindow(typeId = 13, pageCount = -1))
        assertEquals(200, PageWindow.headWindow(typeId = 13, pageCount = 1_000_000))
        // 本来就不深的分类不受影响
        assertEquals(120, PageWindow.headWindow(typeId = 13, pageCount = 120))
        assertEquals(0, PageWindow.headWindow(typeId = 13, pageCount = 0))
        // 全站混排本来就在 200 页这一档，套上去不多不少
        assertEquals(200, PageWindow.headWindow(typeId = CategoryScope.SITE_FEED_TYPE_ID, pageCount = 2089))
    }

    @Test
    fun `重试次数封顶三次，退避逐次加大`() {
        // 一次抖动就让整个分类剩下的页全丢掉，代价是缺一大截内容；但也不能无限追打正在抖动的源
        assertEquals(3, PageWindow.ATTEMPTS)
        assertEquals(500L, PageWindow.backoffMs(1))
        assertEquals(1000L, PageWindow.backoffMs(2))
    }
}
