package com.redtv.tv.feature.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 详情页线路区的措辞（用户 2026-10-31 需求④：「只展示有多少条播放线路」）。
 *
 * 逐条列出手动换线的那排胶囊删掉了，页面上关于线路只剩这一句计数，
 * 所以「几条怎么说、没有线路时说不说」收在一处离线钉住。
 */
class DetailLineCountTest {

    @Test
    fun `多条时报条数`() {
        assertEquals("3 条播放线路", DetailLineCount.label(3))
    }

    @Test
    fun `只有一条也说清`() {
        // 单线是「换不了」而不是「没有」，老人得知道这一部只有一条源
        assertEquals("1 条播放线路", DetailLineCount.label(1))
    }

    @Test
    fun `没有线路时不报 0 条`() {
        assertNull(DetailLineCount.label(0))
        assertNull(DetailLineCount.label(-1))
    }
}
