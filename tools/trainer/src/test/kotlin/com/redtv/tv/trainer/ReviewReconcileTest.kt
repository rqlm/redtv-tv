package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 收口四态（spec §9.3）：台账说了不留，到底哪一步还没落地 */
class ReviewReconcileTest {

    private fun pair(title: String, year: String? = "2020") = TitleYearPair(title, year)

    private fun key(title: String, year: String? = "2020") = mergeKey(title, year)

    @Test
    fun `台账里说不留但 asset 还活着就是欠账`() {
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("未落地")),
            assetLiveKeys = setOf(key("未落地")),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            tsvKeys = setOf(key("未落地"))
        )
        assertEquals(listOf(key("未落地")), r.debt)
        assertFalse(r.clear)
    }

    @Test
    fun `派生表漏写了也算欠账哪怕库里已经清了`() {
        // 派生表是装机唯一的依据，少一行就等于这条清退从没发生过
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("表外")),
            assetLiveKeys = emptySet(),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            tsvKeys = emptySet()
        )
        assertEquals(listOf(key("表外")), r.debt)
    }

    @Test
    fun `派生表多出的旧行与缺失的新行都算欠账`() {
        val result = ReviewReconcile.compute(
            negatives = listOf(pair("虚构甲"), pair("虚构乙")),
            assetLiveKeys = emptySet(), deviceLiveKeys = emptySet(), deviceKnownKeys = emptySet(),
            tsvKeys = setOf(key("虚构乙"), key("虚构甲", "2021"))
        )
        assertEquals(listOf(key("虚构甲"), key("虚构甲", "2021")), result.debt)
        assertEquals(listOf(key("虚构乙")), result.effective)
        assertFalse(result.clear)
    }

    @Test
    fun `清了 asset 和表但设备上还活着是待装机`() {
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("等装机")),
            assetLiveKeys = emptySet(),
            deviceLiveKeys = setOf(key("等装机")),
            deviceKnownKeys = setOf(key("等装机")),
            tsvKeys = setOf(key("等装机"))
        )
        assertEquals(listOf(key("等装机")), r.pendingInstall)
        assertTrue(r.debt.isEmpty())
        // 待装机不算欠账：asset 与派生表都已就位，剩下的只等用户放行装机那一刀
        assertTrue(r.clear)
    }

    @Test
    fun `三处都清了才算真落地`() {
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("齐了")),
            assetLiveKeys = emptySet(),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = setOf(key("齐了")),
            tsvKeys = setOf(key("齐了"))
        )
        assertEquals(listOf(key("齐了")), r.effective)
        assertTrue(r.clear)
    }

    @Test
    fun `asset 还活着但设备上已经没了要单独报出来`() {
        // 设备比资产更干净 = 覆盖装机会把这一部复活回来。
        // "曾经知道它有"必须由 deviceKnownKeys 给出，否则和下一条「设备上根本没有」在输入上无从区分。
        val r = ReviewReconcile.compute(
            negatives = emptyList(),
            assetLiveKeys = setOf(key("设备已清")),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = setOf(key("设备已清")),
            tsvKeys = emptySet()
        )
        assertEquals(listOf(key("设备已清")), r.assetLiveDevicePurged)
    }

    @Test
    fun `设备上根本没有的条目不算设备已清`() {
        val r = ReviewReconcile.compute(
            negatives = emptyList(),
            assetLiveKeys = setOf(key("只在新库")),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            tsvKeys = emptySet()
        )
        assertTrue(r.assetLiveDevicePurged.isEmpty())
    }

    @Test
    fun `keep 不进负样本也就不进欠账`() {
        val r = ReviewReconcile.compute(
            negatives = emptyList(),
            assetLiveKeys = setOf(key("留下的那部")),
            deviceLiveKeys = setOf(key("留下的那部")),
            deviceKnownKeys = setOf(key("留下的那部")),
            tsvKeys = emptySet()
        )
        assertTrue(r.debt.isEmpty())
        assertTrue(r.pendingInstall.isEmpty())
    }
}
