package com.redtv.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置页右栏【左】的落点判据（需求#7，2026-11-01）。
 *
 * 用户原话：「设置页-已看完栏的交互有问题 焦点影视的左边有影视 但是按左会直接到已看完栏
 * 正常焦点应该是到左边的影视框上」。
 *
 * 2026-11-01 设备轮 r4 判 FAIL 后改的口径：栏内往左走不再由右栏那颗预览处理器抢焦
 * （`requestFocus()` 在按键派发里静默无操作，见 FinishedRowLeftNav 的 KDoc），
 * 改成每张卡自己声明【左】那条边。这里只钉两件能在 JVM 里判对错的事：
 * 每张卡该把【左】声明给谁、处理器在什么情况下才接管。
 * "焦点确实跳到左邻那一张"由雷电设备轮 uiautomator 的 focused 节点量。
 */
class FinishedRowLeftNavTest {

    @Test
    fun `最左那张把左声明给左列那一格`() {
        assertEquals(FinishedCardLeft.Rail, FinishedRowLeftNav.cardLeft(index = 0))
    }

    @Test
    fun `非最左那张把左声明给左邻那张卡`() {
        assertEquals(FinishedCardLeft.PreviousCard, FinishedRowLeftNav.cardLeft(index = 1))
        assertEquals(FinishedCardLeft.PreviousCard, FinishedRowLeftNav.cardLeft(index = 7))
    }

    @Test
    fun `焦点在本行卡上时处理器不接管`() {
        // 接管了就会去抢焦、把键吞掉，而抢焦在按键派发里不生效 —— 这正是 r4 量到的原地不动
        assertFalse(FinishedRowLeftNav.shouldInterceptLeft(index = 0, size = 2))
        assertFalse(FinishedRowLeftNav.shouldInterceptLeft(index = 1, size = 2))
        assertFalse(FinishedRowLeftNav.shouldInterceptLeft(index = 4, size = 8))
    }

    @Test
    fun `焦点不在本行卡上时处理器仍接管交回左列`() {
        // -1 = 焦点停在同组的提示行/按钮上；>= size = 名单刚变短，报上来的位次作废
        assertTrue(FinishedRowLeftNav.shouldInterceptLeft(index = -1, size = 8))
        assertTrue(FinishedRowLeftNav.shouldInterceptLeft(index = 8, size = 8))
        // 其他分组（影视接口/存储空间…）根本没有卡，一律接管 —— BUG-1 的出口不能丢
        assertTrue(FinishedRowLeftNav.shouldInterceptLeft(index = 0, size = 0))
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

    @Test
    fun `不在已看完Tab时陈旧焦点地图不算焦点`() {
        // 跨 Tab 陈旧焦点防护：地图里 id=22 还残留 true，但当前不在「已看完」Tab——
        // 位次必须按 -1，处理器才会把【左】交回左列（否则 BUG-1 在其他 Tab 复发）
        val ids = listOf(11L, 22L, 33L)
        val stale = mapOf(22L to true)
        assertEquals(-1, FinishedRowLeftNav.effectiveFocusedIndex(onFinishedTab = false, ids, stale))
        assertTrue(
            FinishedRowLeftNav.shouldInterceptLeft(
                FinishedRowLeftNav.effectiveFocusedIndex(onFinishedTab = false, ids, stale), ids.size
            )
        )
    }

    @Test
    fun `在已看完Tab时按焦点地图正常算位次`() {
        val ids = listOf(11L, 22L, 33L)
        // 焦点在 index 1 的卡上 → 位次 1，处理器放行（往左归卡片自己的 focusProperties 管）
        val idx = FinishedRowLeftNav.effectiveFocusedIndex(onFinishedTab = true, ids, mapOf(22L to true))
        assertEquals(1, idx)
        assertFalse(FinishedRowLeftNav.shouldInterceptLeft(idx, ids.size))
        // 在已看完 Tab 但没卡报焦点 → 仍 -1 → 接管交回左列
        assertEquals(-1, FinishedRowLeftNav.effectiveFocusedIndex(onFinishedTab = true, ids, emptyMap()))
    }
}
