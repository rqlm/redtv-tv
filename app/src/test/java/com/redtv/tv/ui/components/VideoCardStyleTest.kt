package com.redtv.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 聚焦视觉口径（用户 2026-10-31 选定：照参考 App——白框 + 标题白底黑字）。
 *
 * 这件事发生在 Compose 绘制期，JVM 里没有可断言的下游，只能把"颜色决策"抽成纯函数钉住；
 * 观感（边框粗细、标题条留白）靠设备截图判读。
 */
class VideoCardStyleTest {

    /** 金色是旧口径（colorScheme.secondary），这里顺带钉住"没退回去" */
    private val normalText = 0xFFF7F2ECL
    private val oldGold = 0xFFFFC107L

    @Test
    fun `未聚焦不画边框`() {
        assertNull(VideoCardStyle.borderArgb(false))
    }

    @Test
    fun `聚焦边框是纯白`() {
        assertEquals("聚焦描边必须是白色，不许回到旧的 $oldGold 金色", 0xFFFFFFFFL, VideoCardStyle.borderArgb(true))
    }

    @Test
    fun `未聚焦标题条透明且沿用原字色`() {
        assertEquals(0x00000000L, VideoCardStyle.titleBackgroundArgb(false))
        assertEquals(normalText, VideoCardStyle.titleTextArgb(false, normalText))
    }

    @Test
    fun `聚焦标题条白底黑字`() {
        assertEquals(0xFFFFFFFFL, VideoCardStyle.titleBackgroundArgb(true))
        assertEquals(0xFF000000L, VideoCardStyle.titleTextArgb(true, normalText))
    }
}
