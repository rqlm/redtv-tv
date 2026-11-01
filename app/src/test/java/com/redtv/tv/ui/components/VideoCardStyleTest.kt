package com.redtv.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 海报卡聚焦视觉口径（用户 2026-10-31 裁定 + 2026-11-01 部分撤销）：
 * ①白色**整卡描边**仍然不要，焦点环留在全 App 那套主题金上；
 * ②白色**标题条**两态都保留（11-01 撤销 10-31 需求①里"连底色一起撤"的那一半），白底下用黑字；
 * ③标题超长的那半截，未聚焦时藏起来、聚焦时轮播着放出来。
 *
 * 这几件事都发生在 Compose 绘制期，JVM 里没有可断言的下游，只能把"颜色/开关决策"抽成纯函数钉住；
 * 描边粗细、跑马灯速度、条的圆角与内边距这类观感靠设备截图判读。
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
    fun `标题两态都挂白底`() {
        // 不收状态参数＝两态同一个值：白色标题条是常态装饰，不随聚焦出现或消失
        assertEquals(white, VideoCardStyle.titleBackgroundArgb())
    }

    @Test
    fun `白底下标题字用黑`() {
        // 白底配 onSurface（深色主题下接近白）就是白底白字，那条必须显式给黑
        assertEquals(0xFF000000L, VideoCardStyle.titleTextArgb())
        assertNotEquals(white, VideoCardStyle.titleTextArgb())
    }

    @Test
    fun `只有聚焦时标题才轮播`() {
        assertTrue(VideoCardStyle.titleScrolls(true))
        assertFalse(VideoCardStyle.titleScrolls(false))
    }
}
