package com.redtv.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 海报卡聚焦视觉口径（用户 2026-11-01 最新原话，覆盖 11-01 早先"两态都要白底条"的裁定）：
 * ①白色**整卡描边**仍然不要，焦点环留在全 App 那套主题金上；
 * ②**名称背景动态化**：未聚焦透明、聚焦瞬间变白（白底下用黑字，未聚焦走主题 onSurface）；
 * ③标题超长的那半截，未聚焦时藏起来、聚焦时轮播着放出来。
 *
 * 这几件事都发生在 Compose 绘制期，JVM 里没有可断言的下游，只能把"颜色/开关决策"抽成纯函数钉住；
 * 描边粗细、跑马灯速度、条的圆角与内边距这类观感靠设备截图判读。
 */
class VideoCardStyleTest {

    /** 主题金由调用方从 colorScheme.secondary 传入，样式对象里不许出现写死的白 */
    private val gold = 0xFFFFC107L
    private val white = 0xFFFFFFFFL
    private val onSurface = 0xFFEFEFEFL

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
    fun `未聚焦时标题底透明`() {
        // 11-01 新口径：名称背景默认透明，白条不常驻
        assertEquals(0x00000000L, VideoCardStyle.titleBackgroundArgb(false))
    }

    @Test
    fun `聚焦时标题底瞬间变白`() {
        assertEquals(white, VideoCardStyle.titleBackgroundArgb(true))
    }

    @Test
    fun `聚焦白底下标题字用黑`() {
        // 白底配 onSurface（深色主题下接近白）就是白底白字，那条必须显式给黑
        assertEquals(0xFF000000L, VideoCardStyle.titleTextArgb(true, onSurface))
        assertNotEquals(white, VideoCardStyle.titleTextArgb(true, onSurface))
    }

    @Test
    fun `未聚焦标题字用调用方传入的主题色`() {
        // 透明底上黑字糊成一团，未聚焦必须走 onSurface
        assertEquals(onSurface, VideoCardStyle.titleTextArgb(false, onSurface))
    }

    @Test
    fun `只有聚焦时标题才轮播`() {
        assertTrue(VideoCardStyle.titleScrolls(true))
        assertFalse(VideoCardStyle.titleScrolls(false))
    }
}
