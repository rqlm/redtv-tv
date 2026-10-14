package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 入库口的状态判定只剩这一格纯逻辑，所以能钉死四件事：
 * 出厂阈值谁都压不住；命中才压 0；配额满了照收且计数不涨；未命中不涨计数。
 * 第 3 条是防"模型文件坏了 → 一天之内静默把片库长片能力清零"的那道闸。
 */
class CollectorFilterGateTest {

    private val hitModel = FilterModel(mapOf("总裁" to 1.8342), blockThreshold = 0.8)
    private val shipped = FilterModel(mapOf("总裁" to 1.8342), FilterModel.DISABLED_THRESHOLD)

    @Test
    fun `出厂阈值下连命中特征的也照收`() {
        assertEquals(1 to 0, CollectorService.decideStatus("总裁的替身新娘", shipped, blockedSoFar = 0))
        assertEquals(1 to 7, CollectorService.decideStatus("总裁的替身新娘", shipped, blockedSoFar = 7))
    }

    @Test
    fun `开启后命中特征压成拦停态并把计数推进一格`() {
        assertEquals(0 to 1, CollectorService.decideStatus("总裁的替身新娘", hitModel, blockedSoFar = 0))
    }

    @Test
    fun `配额用满时拦停改成照收，计数不再推进`() {
        val quota = CollectorService.BLOCK_QUOTA_PER_ROUND
        assertEquals(
            1 to quota,
            CollectorService.decideStatus("总裁的替身新娘", hitModel, blockedSoFar = quota)
        )
    }

    @Test
    fun `没命中特征的既不收进拦停态也不消耗配额`() {
        assertEquals(1 to 3, CollectorService.decideStatus("亮剑", hitModel, blockedSoFar = 3))
    }
}
