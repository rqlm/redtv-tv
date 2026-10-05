package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 左右键连按合并：攒够一段静默才跳一次，气泡显示累计总秒数。
 */
class SkipAccumulatorTest {

    @Test
    fun `连按三次合成一次45秒跳转`() {
        val skip = SkipAccumulator()
        assertEquals(15, skip.press(0L, 15))
        assertEquals(30, skip.press(5_000L, 15))
        assertEquals(45, skip.press(9_000L, 15))
        assertEquals(45_000L, skip.commitAt(600_000L))
    }

    @Test
    fun `落点按首拍起点算 不把累计期间走掉的时间算丢`() {
        val skip = SkipAccumulator()
        skip.press(10_000L, 15)
        skip.press(999_999L, 15)
        assertEquals(40_000L, skip.commitAt(600_000L))
    }

    @Test
    fun `落地后重新起算 下一轮从新位置累加`() {
        val skip = SkipAccumulator()
        skip.press(0L, 15)
        assertEquals(15_000L, skip.commitAt(600_000L))
        skip.press(45_000L, 15)
        assertEquals(60_000L, skip.commitAt(600_000L))
    }

    @Test
    fun `快进不越过片尾`() {
        val skip = SkipAccumulator()
        repeat(10) { skip.press(60_000L, 15) }
        assertEquals(70_000L, skip.commitAt(70_000L))
    }

    @Test
    fun `快退到底不出现负位置`() {
        val skip = SkipAccumulator()
        repeat(2) { skip.press(10_000L, -15) }
        assertEquals(0L, skip.commitAt(0L))
    }

    @Test
    fun `一快进一快退正好抵消时不落地`() {
        val skip = SkipAccumulator()
        assertEquals(15, skip.press(30_000L, 15))
        assertEquals(0, skip.press(30_000L, -15))
        assertNull(skip.commitAt(600_000L))
    }

    @Test
    fun `换集换线后作废 不会把上一集的落点带过来`() {
        val skip = SkipAccumulator()
        skip.press(30_000L, 15)
        skip.cancel()
        assertNull(skip.commitAt(600_000L))
    }

    @Test
    fun `气泡文案按累计秒数报方向`() {
        assertEquals("快进 45 秒", skipFlashText(45))
        assertEquals("快退 30 秒", skipFlashText(-30))
        assertEquals("已回到原位", skipFlashText(0))
    }
}
