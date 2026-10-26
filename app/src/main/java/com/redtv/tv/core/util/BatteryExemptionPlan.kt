package com.redtv.tv.core.util

/**
 * 电池优化豁免的请求时机：系统弹窗只在用户从未授予、我们也从未问过时出现一次。
 * 纯函数，方便把"只问一次"的口径钉在单测里；Android API 的分支判断留在调用方。
 */
object BatteryExemptionPlan {

    private const val MIN_SDK = 23

    fun shouldAsk(sdkInt: Int, alreadyGranted: Boolean, alreadyAsked: Boolean): Boolean =
        sdkInt >= MIN_SDK && !alreadyGranted && !alreadyAsked
}
