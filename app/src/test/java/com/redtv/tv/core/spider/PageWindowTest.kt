package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageWindowTest {

    @Test
    fun `上限是 200 页，不再是硬编码的 50`() {
        // 大源一个热门分类能排到几百页，50 页正好卡在内容中间还不留痕
        assertEquals(200, PageWindow.MAX_PAGES)
    }

    @Test
    fun `源报的总页数还没到就算正常收尾，不算触顶`() {
        assertFalse(PageWindow.hitCap(finishedPage = 30, pageCount = 30))
        assertFalse(PageWindow.hitCap(finishedPage = 12, pageCount = 300))
    }

    @Test
    fun `刚好跑满上限且源说还有后续才算触顶`() {
        assertTrue(PageWindow.hitCap(finishedPage = 200, pageCount = 260))
        assertFalse(PageWindow.hitCap(finishedPage = 199, pageCount = 260))
    }

    @Test
    fun `跑满上限但内容也正好到头不算触顶`() {
        assertFalse(PageWindow.hitCap(finishedPage = 200, pageCount = 200))
    }

    @Test
    fun `源没报总页数时不按触顶报，那是另一笔账`() {
        // pageCount<=0 由 pageCountUnknown 单独报，混写成"被上限卡住"会把根因指错地方
        assertFalse(PageWindow.hitCap(finishedPage = 200, pageCount = 0))
        assertFalse(PageWindow.hitCap(finishedPage = 200, pageCount = -1))
    }

    @Test
    fun `重试次数封顶三次，退避逐次加大`() {
        // 一次抖动就让整个分类剩下的页全丢掉，代价是缺一大截内容；但也不能无限追打正在抖动的源
        assertEquals(3, PageWindow.ATTEMPTS)
        assertEquals(500L, PageWindow.backoffMs(1))
        assertEquals(1000L, PageWindow.backoffMs(2))
    }
}
