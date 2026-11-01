package com.redtv.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 设置页右栏【左】该落到哪一格（需求#7，2026-11-01）。
 *
 * 用户原话：「设置页-已看完栏的交互有问题 焦点影视的左边有影视 但是按左会直接到已看完栏
 * 正常焦点应该是到左边的影视框上」。
 * 抽成纯函数是因为"卡片实际跳到哪一张"只有雷电设备轮量得到，而"这一键该不该接管、
 * 接管给谁"是能在 JVM 里判对错的。
 */
class FinishedRowLeftNavTest {

    @Test
    fun `非最左那张按左落左边那一格`() {
        assertEquals(2, FinishedRowLeftNav.leftTarget(index = 3, size = 8))
        assertEquals(0, FinishedRowLeftNav.leftTarget(index = 1, size = 8))
    }

    @Test
    fun `最左那张不接管留给左列出口`() {
        assertNull(FinishedRowLeftNav.leftTarget(index = 0, size = 8))
    }

    @Test
    fun `只有一张卡时没有左邻`() {
        assertNull(FinishedRowLeftNav.leftTarget(index = 0, size = 1))
    }

    @Test
    fun `焦点位次不在这一栏里就不接管`() {
        // -1 = 焦点根本不在卡上（停在同组的按钮/行上）；>= size = 列表刚变短，报上来的位次已经作废
        assertNull(FinishedRowLeftNav.leftTarget(index = -1, size = 8))
        assertNull(FinishedRowLeftNav.leftTarget(index = 8, size = 8))
        assertNull(FinishedRowLeftNav.leftTarget(index = 0, size = 0))
    }

    @Test
    fun `从各卡自报的焦点算出焦点位次`() {
        val ids = listOf(11L, 22L, 33L)
        assertEquals(1, FinishedRowLeftNav.focusedIndex(ids, mapOf(11L to false, 22L to true, 33L to false)))
        // 没有卡报焦点 → -1，交回左列那一格
        assertEquals(-1, FinishedRowLeftNav.focusedIndex(ids, emptyMap()))
        assertEquals(-1, FinishedRowLeftNav.focusedIndex(ids, mapOf(11L to false, 22L to false)))
    }

    @Test
    fun `焦点地图里作废的条目不算焦点`() {
        // 清退/刷新后 finished 换了名单，地图里残留的旧 id 不该把焦点算到不存在的位次上
        val ids = listOf(11L, 22L)
        assertEquals(-1, FinishedRowLeftNav.focusedIndex(ids, mapOf(99L to true)))
    }
}
