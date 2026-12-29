package com.redtv.tv.ui.components

import androidx.compose.ui.graphics.Color
import com.redtv.tv.ui.theme.RedtvTokens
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
    private val gold = RedtvTokens.Gold
    private val onSurface = RedtvTokens.Ivory

    @Test
    fun `未聚焦海报不挂描边`() {
        assertNull(VideoCardStyle.focusBorder(false, gold))
    }

    @Test
    fun `聚焦环使用主题金并响应自定义主题`() {
        assertEquals(gold, VideoCardStyle.focusBorder(true, gold))
        assertNotEquals(Color.White, VideoCardStyle.focusBorder(true, gold))
        assertEquals(Color.Cyan, VideoCardStyle.focusBorder(true, Color.Cyan))
    }

    @Test
    fun `聚焦时标题字提亮为纯白`() {
        assertEquals(Color.White, VideoCardStyle.titleColor(true, onSurface))
    }

    @Test
    fun `未聚焦标题字用调用方传入的主题色`() {
        assertEquals(onSurface, VideoCardStyle.titleColor(false, onSurface))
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
