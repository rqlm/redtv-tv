package com.redtv.tv.core.spider

import android.os.SystemClock
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 采集让路闸门的不变量：没人看片时全速，看片时只在"不缓冲且按键已满 5 秒"的缝隙里推进
 */
class PlaybackGateTest {

    @Before
    fun setUp() {
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 100_000L
    }

    @After
    fun tearDown() {
        unmockkAll()
        PlaybackGate.watchStopped()
    }

    @Test
    fun `没人看片时不拦采集`() {
        PlaybackGate.watchStopped()
        assertTrue(PlaybackGate.quiet())
    }

    @Test
    fun `刚进播放页即可推进`() {
        PlaybackGate.watchStarted()
        assertTrue(PlaybackGate.quiet())
    }

    @Test
    fun `按键后五秒内不推进_满五秒放行`() {
        PlaybackGate.watchStarted()
        every { SystemClock.elapsedRealtime() } returns 200_000L
        PlaybackGate.onInteraction()

        every { SystemClock.elapsedRealtime() } returns 204_999L
        assertFalse(PlaybackGate.quiet())

        every { SystemClock.elapsedRealtime() } returns 205_000L
        assertTrue(PlaybackGate.quiet())
    }

    @Test
    fun `缓冲期间一律不推进`() {
        PlaybackGate.watchStarted()
        PlaybackGate.onBuffering(true)
        assertFalse(PlaybackGate.quiet())
        PlaybackGate.onBuffering(false)
        assertTrue(PlaybackGate.quiet())
    }

    @Test
    fun `离开播放页后缓冲标记一并清零`() {
        PlaybackGate.watchStarted()
        every { SystemClock.elapsedRealtime() } returns 200_000L
        PlaybackGate.onInteraction()
        PlaybackGate.onBuffering(true)
        assertFalse(PlaybackGate.quiet())

        PlaybackGate.watchStopped()
        assertTrue(PlaybackGate.quiet())
    }
}
