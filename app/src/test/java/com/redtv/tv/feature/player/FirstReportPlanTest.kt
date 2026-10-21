package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 首报留痕的动作表：起播 5 秒这一拍如果不在播（playing=false），要当场记一行 warn，
 * 不能像原先那样静默跳过、再等满 15 秒。判据只到「不在播」，不到「一定在缓冲」。
 */
class FirstReportPlanTest {

    @Test
    fun `首拍在播就报进度`() {
        assertEquals(FirstReportPlan.Action.REPORT, FirstReportPlan.action(isFirstTick = true, playing = true))
    }

    @Test
    fun `首拍仍在缓冲就当场警告`() {
        assertEquals(
            FirstReportPlan.Action.WARN_BUFFERING,
            FirstReportPlan.action(isFirstTick = true, playing = false)
        )
    }

    @Test
    fun `非首拍在播照常报进度`() {
        assertEquals(FirstReportPlan.Action.REPORT, FirstReportPlan.action(isFirstTick = false, playing = true))
    }

    @Test
    fun `非首拍仍在缓冲才静默跳过`() {
        assertEquals(FirstReportPlan.Action.SKIP, FirstReportPlan.action(isFirstTick = false, playing = false))
    }
}
