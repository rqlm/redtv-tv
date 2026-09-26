package com.redtv.tv.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NetworkMonitor 未初始化时的安全默认值（防误报断网的守护逻辑）
 */
class NetworkMonitorTest {

    @Test
    fun `未初始化时默认在线 防止误报断网`() {
        // JVM 单测环境下 init 从未执行（cm==null），currentOnline 必须放行
        assertTrue(NetworkMonitor.currentOnline())
    }

    @Test
    fun `未初始化时初始 StateFlow 值为在线`() {
        assertEquals(true, NetworkMonitor.isOnline.value)
    }
}
