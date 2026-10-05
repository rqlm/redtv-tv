package com.redtv.tv.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 判死前复核：播放器此刻其实还活着，就不许把这条线烧掉。
 * 误烧累积到全部线路，就会在正常画面上盖一层"所有线路都无法播放"。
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
