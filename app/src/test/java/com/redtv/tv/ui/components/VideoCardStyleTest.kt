package com.redtv.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 海报卡聚焦视觉口径（用户 2026-10-31 二次裁定）：
 * ①白色整卡描边与标题白底黑字条全部撤掉，焦点环回到全 App 那套主题金；
 * ②标题超长的那半截，未聚焦时藏起来、聚焦时轮播着放出来。
 *
 * 这两件事都发生在 Compose 绘制期，JVM 里没有可断言的下游，只能把"颜色/开关决策"抽成纯函数钉住；
 * 描边粗细、跑马灯速度这类观感靠设备截图判读。
 */
class VideoCardStyleTest {

    /** 主题金由调用方从 colorScheme.secondary 传入，样式对象里不许出现写死的白 */
    private val gold = 0xFFFFC107L
    private val white = 0xFFFFFFFFL

    @Test
    fun `未聚焦整条描边都不挂`() {
        assertNull(VideoCardStyle.focusBorderArgb(false, gold))
    }

    @Test
    fun `聚焦描边取调用方给的主题金不取白`() {
        val argb = VideoCardStyle.focusBorderArgb(true, gold)
        assertEquals(gold, argb)
        assertNotEquals(white, argb)
    }

    @Test
    fun `标题任何一态都没有底色`() {
        // 唯一出处、不收状态参数：白色标题条是 10-31 被用户否掉的方案，不许再以任何一态回来
        assertEquals("白色标题条已被用户否掉，聚焦态也不许留底色", 0x00000000L, VideoCardStyle.titleBackgroundArgb())
        assertNotEquals(white, VideoCardStyle.titleBackgroundArgb())
    }

    @Test
    fun `只有聚焦时标题才轮播`() {
        assertTrue(VideoCardStyle.titleScrolls(true))
        assertFalse(VideoCardStyle.titleScrolls(false))
    }
}
