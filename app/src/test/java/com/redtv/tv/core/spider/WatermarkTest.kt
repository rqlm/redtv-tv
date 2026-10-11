package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「站×分类」时间水位线的纯逻辑。
 *
 * 为什么不用页号记账（取证结论 A，15 站三页连采）：列表严格按 `vod_time` 倒序，源站一插新片整列就往下移，
 * "第 37 页采过了"第二天指向的是另一批内容，头部新片会永久漏采。时间水位线记的是"已经覆盖到多新"，
 * 与页号无关。
 */
class WatermarkTest {

    /** 整页一条时间都没有（老 CMS 不给 vod_time）：既不能判停也不能推进，否则会把没采过的当成采过了 */
    @Test
    fun `整页无时间字段时不推进也不判停`() {
        val d = Watermark.decide(emptyList(), prev = 1000L)
        assertFalse(d.stop)
        assertTrue(d.timeUnknown)
        assertEquals(0L, d.newestMs)
    }

    /** 空页与"有内容但没时间"在判停上走同一条路：这页没学到任何东西，水位线原地不动 */
    @Test
    fun `条目时间全为零等于没时间字段`() {
        val d = Watermark.decide(listOf(0L, 0L), prev = 1000L)
        assertFalse(d.stop)
        assertTrue(d.timeUnknown)
    }

    /** 严格倒序 ⇒ 一旦出现不比水位线新的，后面全是老的，本页处理完就收手 */
    @Test
    fun `增量页里有新有条_本页处理完即判停`() {
        val d = Watermark.decide(listOf(9_000L, 8_000L, 1_000L, 900L), prev = 1_000L)
        assertTrue(d.stop)
        assertEquals(9_000L, d.newestMs)
        assertFalse(d.timeUnknown)
    }

    @Test
    fun `整页都比水位线新时继续往下翻`() {
        val d = Watermark.decide(listOf(9_000L, 5_000L), prev = 1_000L)
        assertFalse(d.stop)
        assertEquals(9_000L, d.newestMs)
    }

    /** 首轮没有水位线（prev=0）：任何真实时间都比它新，深采不会因为判停条件被提前掐断 */
    @Test
    fun `无水位线时永不判停`() {
        val d = Watermark.decide(listOf(10L, 5L, 1L), prev = 0L)
        assertFalse(d.stop)
        assertEquals(10L, d.newestMs)
    }

    @Test
    fun `水位线推进只认比它新的那批`() {
        val prev = Watermark(1L, 13, "国产剧", newestSeenMs = 1_000L, deepDone = true)
        val after = Watermark.advance(Watermark.decide(listOf(9_000L, 5_000L), prev = 1_000L), prev)
        assertEquals(9_000L, after.newestSeenMs)
        assertTrue("深度已经铺完的分类不能因为一轮增量就退回未铺完", after.deepDone)
    }

    /** 源站时钟回摆/脏时间不能把水位线往回拖——往回退就等于"已经采过的又要重采一遍"，更糟的是漏掉被拖走的那段 */
    @Test
    fun `水位线绝不后退`() {
        val prev = Watermark(1L, 13, "国产剧", newestSeenMs = 9_000L, deepDone = true)
        val after = Watermark.advance(Watermark.decide(listOf(100L), prev = 9_000L), prev)
        assertEquals(9_000L, after.newestSeenMs)
    }

    @Test
    fun `没有新内容时原地不动`() {
        val prev = Watermark(1L, 13, "国产剧", 1_000L, deepDone = true)
        assertEquals(1_000L, Watermark.advance(Watermark.decide(emptyList(), prev = 1_000L), prev).newestSeenMs)
    }

    /** 没有 prev（这一类第一次碰）时，advance 从 0 起步并把站与分类的号贴上 */
    @Test
    fun `首轮推进从零起`() {
        val after = Watermark.advance(Watermark.decide(listOf(7_000L), prev = 0L), prev = null)
        assertEquals(7_000L, after.newestSeenMs)
        assertFalse(after.deepDone)
    }

    @Test
    fun `首轮深采建水位线`() {
        val w = Watermark.forDeepPass(siteId = 1L, typeId = 13, categoryName = "国产剧", newestSeenMs = 7_000L)
        assertTrue(w.deepDone)
        assertEquals(7_000L, w.newestSeenMs)
        assertEquals(13, w.typeId)
        assertEquals(1L, w.siteId)
    }

    /** typeId 只是编号，源站可以把它改挂到别的分类上；名字不同就必须重铺，不能拿旧水位线判停 */
    @Test
    fun `分类名变了水位线作废`() {
        val prev = Watermark(1L, 13, "国产剧", 5_000L, deepDone = true)
        assertTrue(Watermark.isStale(prev, categoryName = "TV影院"))
        assertFalse(Watermark.isStale(prev, categoryName = "国产剧"))
    }

    /** 全站混排那条候选没有分类名（两边都是空串），不能被"名字变了"误判成失效 */
    @Test
    fun `全站混排用空名也自洽`() {
        val feed = Watermark.forDeepPass(siteId = 1L, typeId = CategoryScope.SITE_FEED_TYPE_ID, categoryName = "", newestSeenMs = 3_000L)
        assertTrue(feed.deepDone)
        assertFalse(Watermark.isStale(feed, categoryName = ""))
        assertEquals(4_000L, Watermark.advance(Watermark.decide(listOf(4_000L), prev = 3_000L), feed).newestSeenMs)
    }
}
