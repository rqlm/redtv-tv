package com.redtv.tv.core.spider

import com.redtv.tv.core.data.local.SourceCursorEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 水位线与库表行之间的换算。这里钉住的是「deep_done 在库里是 INTEGER 0/1」这件事：
 * 项目没给 Room 配 TypeConverter，写反了就会让一个从没铺过底的分类被读成"已经铺完"，
 * 从此只做头部增量，后面几千页再也没人翻。
 */
class CollectWatermarkTest {

    @Test
    fun `铺完底的行读回来自带深采已付清`() {
        val row = SourceCursorEntity(siteId = 3, typeId = 5, categoryName = "国产剧", newestMs = 1_700_000_000_000L, deepDone = 1)
        val wm = row.toWatermark()
        assertTrue(wm.deepDone)
        assertEquals(3L, wm.siteId)
        assertEquals(5, wm.typeId)
        assertEquals("国产剧", wm.categoryName)
        assertEquals(1_700_000_000_000L, wm.newestSeenMs)
    }

    @Test
    fun `深度没铺完的行读回来仍是半成品`() {
        assertFalse(
            SourceCursorEntity(siteId = 1, typeId = 0, categoryName = "", newestMs = 0L, deepDone = 0)
                .toWatermark().deepDone
        )
    }

    @Test
    fun `布尔写库落成零一不含糊`() {
        assertEquals(1, Watermark(1L, 2, "战争片", 10L, deepDone = true).toCursorEntity().deepDone)
        assertEquals(0, Watermark(1L, 2, "战争片", 10L, deepDone = false).toCursorEntity().deepDone)
    }

    @Test
    fun `首轮铺到底落库再读回来不需要第二趟`() {
        // 本轮刚铺完底时内存里的 deepDone 还是 false（读自上一轮），落库那一下由调用方强制置真
        val fresh = Watermark.forDeepPass(siteId = 7, typeId = 4, categoryName = "内地剧", newestSeenMs = 999L)
        val back = fresh.toCursorEntity().toWatermark()
        assertEquals(fresh, back)
        assertTrue(back.deepDone)
    }

    @Test
    fun `全站混排那一行靠typeId为零辨认名字留空`() {
        val row = Watermark(2L, CategoryScope.SITE_FEED_TYPE_ID, "", 500L, deepDone = true).toCursorEntity()
        assertEquals(0, row.typeId)
        assertEquals("", row.categoryName)
        assertTrue(row.toWatermark().deepDone)
    }
}
