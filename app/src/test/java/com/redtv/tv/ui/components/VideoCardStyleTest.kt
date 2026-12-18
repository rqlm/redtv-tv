package com.redtv.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 海报卡聚焦视觉口径（2026-12-18 UI/UX 重做「放映厅 · 红幕鎏金」，取代 11-01 的白底标题条口径）：
 * ①焦点环统一为鎏金（全 App 开启，不再按页关闭），不画整卡白框；
 * ②名称底两态透明——焦点由鎏金环 + 缩放 + 字色提亮承担，不再用白底黑字条；
 * ③聚焦时标题字色提亮为纯白并加粗，未聚焦走主题 onSurface（象牙白）；
 * ④标题超长的那半截，未聚焦时藏起来、聚焦时轮播着放出来；
 * ⑤「当前焦点」小胶囊只在聚焦态显示（焦点不靠颜色单一通道表达）。
 *
 * 这几件事都发生在 Compose 绘制期，JVM 里没有可断言的下游，只能把"颜色/开关决策"抽成纯函数钉住；
 * 描边粗细、跑马灯速度、圆角与内边距这类观感靠设备截图判读。
 */
class VideoCardStyleTest {

    /** 主题金由调用方从 colorScheme.secondary 传入，样式对象里不许出现写死的白 */
    private val gold = 0xFFE9B44CL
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

    // 12-18 重做：鎏金焦点环全 App 统一开启（首页/详情/搜索/设置同一套焦点语言）；
    // ringEnabled=false 仅保留给个别不需要环的场景。关闭时聚焦也不画环
    // （整条不挂，`border(0.dp)` 是发丝线不是无边框）。
    @Test
    fun `关闭金框的页聚焦时整条环都不挂`() {
        assertNull(VideoCardStyle.focusBorderArgb(true, gold, ringEnabled = false))
        assertNull(VideoCardStyle.focusBorderArgb(false, gold, ringEnabled = false))
    }

    @Test
    fun `开启金框的页聚焦才画环未聚焦仍不画`() {
        assertEquals(gold, VideoCardStyle.focusBorderArgb(true, gold, ringEnabled = true))
        assertNull(VideoCardStyle.focusBorderArgb(false, gold, ringEnabled = true))
    }

    @Test
    fun `未聚焦时标题底透明`() {
        // 11-01 新口径：名称背景默认透明，白条不常驻
        assertEquals(0x00000000L, VideoCardStyle.titleBackgroundArgb(false))
    }

    @Test
    fun `聚焦时标题底仍透明`() {
        // 12-18 重做：不再用白底条，焦点由鎏金环 + 缩放 + 字色提亮表达
        assertEquals(0x00000000L, VideoCardStyle.titleBackgroundArgb(true))
    }

    @Test
    fun `聚焦时标题字提亮为纯白`() {
        assertEquals(white, VideoCardStyle.titleTextArgb(true, onSurface))
        assertNotEquals(0xFF000000L, VideoCardStyle.titleTextArgb(true, onSurface))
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

    @Test
    fun `当前焦点文案只在聚焦态显示`() {
        assertNull(VideoCardStyle.focusLabel(false, "当前焦点"))
        assertEquals("当前焦点", VideoCardStyle.focusLabel(true, "当前焦点"))
        assertNull(VideoCardStyle.focusLabel(true, " "))
    }
}
