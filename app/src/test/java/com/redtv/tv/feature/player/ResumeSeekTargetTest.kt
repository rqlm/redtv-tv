package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 换线/续播落点只在新线路时长已知时才 seek：未知时长下跳过去可能越过片尾，被播放器当成播完直接进下一集。
 */
class ResumeSeekTargetTest {

    @Test
    fun `时长未知时不 seek`() {
        assertNull(resumeSeekTargetMs(600, 0L))
    }

    @Test
    fun `时长为 TIME_UNSET 时不 seek`() {
        assertNull(resumeSeekTargetMs(600, Long.MIN_VALUE))
    }

    @Test
    fun `没有续播点时不 seek`() {
        assertNull(resumeSeekTargetMs(0, 2_700_000L))
    }

    @Test
    fun `续播点在片长内按原位落地`() {
        assertEquals(600_000L, resumeSeekTargetMs(600, 2_700_000L))
    }

    @Test
    fun `续播点超过片尾时不 seek 免得秒退进下一集`() {
        assertNull(resumeSeekTargetMs(3_000, 2_700_000L))
    }

    @Test
    fun `续播点正好等于片长时不 seek`() {
        assertNull(resumeSeekTargetMs(2_700, 2_700_000L))
    }
}
