package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 广告跳过轮询的纯判据：只在播放中跳，同一窗只跳一次，落点=窗尾+余量。
 */
class AdSkipGuardTest {

    private val win = 60_000L..120_000L

    @Test
    fun `暂停态即使位置落在窗内也不跳`() {
        assertNull(AdSkipGuard.decide(90_000L, isPlaying = false, windows = listOf(win), skipped = emptySet()))
    }

    @Test
    fun `已作废的窗第二次调用不再跳`() {
        assertEquals(win, AdSkipGuard.decide(90_000L, isPlaying = true, windows = listOf(win), skipped = emptySet()))
        assertNull(AdSkipGuard.decide(90_000L, isPlaying = true, windows = listOf(win), skipped = setOf(win)))
    }

    @Test
    fun `窗外不跳 命中时落点是窗尾加200毫秒余量`() {
        assertNull(AdSkipGuard.decide(10_000L, isPlaying = true, windows = listOf(win), skipped = emptySet()))
        val hit = AdSkipGuard.decide(90_000L, isPlaying = true, windows = listOf(win), skipped = emptySet())
        assertEquals(120_200L, hit!!.last + AdSkipGuard.LAND_OFFSET_MS)
        assertEquals(200L, AdSkipGuard.LAND_OFFSET_MS)
    }

    @Test
    fun `窗集合换新作废集合由调用方重置后新窗照常可跳`() {
        val newWin = 30_000L..45_000L
        assertEquals(newWin, AdSkipGuard.decide(40_000L, isPlaying = true, windows = listOf(newWin), skipped = setOf(win)))
        assertEquals(win, AdSkipGuard.decide(90_000L, isPlaying = true, windows = listOf(win), skipped = emptySet()))
    }
}
