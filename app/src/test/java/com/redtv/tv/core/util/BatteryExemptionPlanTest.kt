package com.redtv.tv.core.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryExemptionPlanTest {

    @Test
    fun `Android 6 以下不请求`() {
        assertFalse(BatteryExemptionPlan.shouldAsk(sdkInt = 22, alreadyGranted = false, alreadyAsked = false))
    }

    @Test
    fun `未授予且未问过才请求`() {
        assertTrue(BatteryExemptionPlan.shouldAsk(sdkInt = 23, alreadyGranted = false, alreadyAsked = false))
    }

    @Test
    fun `已授予不再请求`() {
        assertFalse(BatteryExemptionPlan.shouldAsk(sdkInt = 34, alreadyGranted = true, alreadyAsked = false))
    }

    @Test
    fun `问过就不再请求`() {
        assertFalse(BatteryExemptionPlan.shouldAsk(sdkInt = 34, alreadyGranted = false, alreadyAsked = true))
    }

    @Test
    fun `已授予且问过不请求`() {
        assertFalse(BatteryExemptionPlan.shouldAsk(sdkInt = 34, alreadyGranted = true, alreadyAsked = true))
    }
}
