package com.redtv.tv.core.common

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段一只问两件事：这一条**像不像非红**、以及**像在哪一个字**。
 * 关键口径：「没算」与「算了、很像红」必须能分开——空模型返回 UNSCORED，不返回中性的 0.5。
 */
class FilterSuspectTest {

    private val model = FilterModel(
        weights = mapOf("t:总裁" to 1.8342, "t:和离" to 1.7011),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    @Test
    fun `命中特征时给分数与权重最高的那片`() {
        val suspect = model.suspectOf(FilterInput("总裁与公主的和离大戏"))
        assertTrue("命中特征就该高于中性值", suspect.score > 0.5)
        assertEquals("总裁", suspect.reason)
        assertEquals(FilterChannel.TITLE, suspect.channel)
    }

    @Test
    fun `一个特征都没命中时是零点五与空理由`() {
        val suspect = model.suspectOf(FilterInput("亮剑"))
        assertEquals(0.5, suspect.score, 1e-9)
        assertEquals("", suspect.reason)
    }

    @Test
    fun `空模型是没算过，不是打了对半分`() {
        val suspect = FilterModel.EMPTY.suspectOf(FilterInput("总裁与和离"))
        assertEquals(FilterModel.UNSCORED, suspect.score, 1e-9)
        assertEquals("", suspect.reason)
    }
}
