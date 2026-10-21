package com.redtv.tv.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 判死前复核：播放器此刻其实还活着，就不许把这条线烧掉。
 * 误烧累积到全部线路，就会在正常画面上盖一层"所有线路都无法播放"。
 *
 * 续播点的取值同样受这道门约束：看门狗调用 failLine 前必须先对 player.currentPosition 做
 * coerceAtLeast(0L)。播放器报错后（以及未起播的 IDLE 态）currentPosition 可能是 C.TIME_UNSET
 * （Long.MIN_VALUE + 1）。不夹的后果不是归零——JVM 实算（jshell）：
 * -9223372036854775807 /1000 朝零截断得 -9223372036854775，再 toInt() 只留低 32 位，
 * 翻成正的 1511828489，于是 resumeSec > 0 成立，seekTo 把位置甩到四十多年后的片尾。
 * 这一行抽不出纯函数（判据只有「别小于 0」），只能在调用点夹一次。
 */
class AbandonGuardTest {

    @Test
    fun `出过首帧的线不判死`() {
        assertFalse(shouldAbandonLine(isReady = true, isPlaying = true))
        // 用户暂停时 READY=true、isPlaying=false，报错回调不该把片源换掉
        assertFalse(shouldAbandonLine(isReady = true, isPlaying = false))
    }

    @Test
    fun `状态自相矛盾时按活着处理`() {
        assertFalse(shouldAbandonLine(isReady = false, isPlaying = true))
    }

    @Test
    fun `没出过首帧才判死`() {
        // 起播超时（一直 BUFFERING）和播放器报错（回到 IDLE）都落在这里
        assertTrue(shouldAbandonLine(isReady = false, isPlaying = false))
    }
}
