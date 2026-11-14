package com.redtv.tv.core.data

import android.content.Context

/**
 * 播放侧（core.spider）留给 feature 层的端口——AR-03 接口反转。
 *
 * 为什么反转：播放页过去直接 import `core.spider.PlaybackGate` / `core.spider.CollectScheduler`，
 * UI 层越过数据层端口去碰采集实现，采集一改规格就牵动播放页。这里把播放页**真正要喊的那几句话**
 * 收成接口，实现仍留在 spider（现有 object 直接 implements），装配点在 `ServiceLocator`。
 *
 * 方向与 [SpiderPorts] 相反：那一组是"数据层要问采集层"，这一组是"feature 层要通知采集层"，
 * 两侧都经 `core:data` 的接口，feature 与 spider 之间不再有编译期依赖。
 * 守卫见 `FeatureDiGuardTest`（feature 层禁止出现 spider 的包前缀）。
 */

/** 采集让路闸门：正在看片时给播放让路，用户按键/缓冲期间不推进采集 */
interface PlaybackPort {
    /** 进入播放页 */
    fun watchStarted()

    /** 离开播放页：解除让路限制 */
    fun watchStopped()

    /** 播放器缓冲状态变化 */
    fun onBuffering(active: Boolean)

    /** 用户按键：静默窗口重新计时 */
    fun onInteraction()
}

/** 采集触发口：连续播稳一段后顺手排一轮工单 */
fun interface CollectSchedulePort {
    fun scheduleIfIdle(context: Context)
}
