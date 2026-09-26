package com.redtv.tv.core.spider

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * 凌晨 04:00 采集调度延迟的不变量
 */
class CollectWorkerDelayTest {

    @Test
    fun `延迟恒为正且不超过24小时`() {
        val delay = calculateNextCollectDelay()
        assertTrue("delay=$delay 应为正", delay > 0)
        assertTrue("delay=$delay 应 ≤24h", delay <= 24 * 60 * 60 * 1000L)
    }

    @Test
    fun `延迟落点必是凌晨4点整`() {
        val delay = calculateNextCollectDelay()
        val target = Calendar.getInstance().apply {
            timeInMillis = timeInMillis + delay
        }
        assertTrue("落点小时=${target.get(Calendar.HOUR_OF_DAY)}", target.get(Calendar.HOUR_OF_DAY) == 4)
        assertTrue("落点分钟=${target.get(Calendar.MINUTE)}", target.get(Calendar.MINUTE) == 0)
    }
}
