package com.redtv.tv.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * R5③-NEW（#361）：首页「回到顶部」之后，继续观看那一行不许被拖回第一张。
 *
 * 根因不在滚动位（横向 ScrollState 提在页面层，回顶不动它），而在回顶那一下的**焦点落点**：
 * 旧代码把焦点交给续播行第一张卡，而 Compose 焦点系统会对新焦点节点做 bringIntoView，
 * 第一张卡这时在视口左侧外，容器于是把行滚回 0。BUG-2 那轮补测在雷电上量到旧包 2/2 rep、新包 2/2 rep
 * 全是「保持=否」（ATV 那轮判不适用——起手片库进度 0 行，那一格根本不发射），
 * 旧包新包同现＝改造前的存量缺口。出处：RELEASES.md「BUG-2 放行门裁定结果」第 3 条 + 本工单取证
 * `docs/superpowers/specs/evidence/2026-10-20-r361-backtotop-hscroll/README.md`。
 *
 * 修法只有一个方向：焦点交给**当前完整可见的那一张**。节点本就在视口里，bringIntoView 是空操作，
 * 行的横向位自然保住。所以这张表测的就是"该给哪一张"。
 */
class HomeBackToTopFocusTest {

    private val stride = 1000

    @Test
    fun `没量出卡片步长时不猜，回第 0 张（与改造前逐字一致）`() {
        assertEquals(0, HomeBackToTopFocus.visibleIndex(scrollPx = 3500, stridePx = 0, count = 20))
        assertEquals(0, HomeBackToTopFocus.visibleIndex(scrollPx = 3500, stridePx = -1, count = 20))
    }

    @Test
    fun `行是空的没有卡可给`() {
        assertEquals(0, HomeBackToTopFocus.visibleIndex(scrollPx = 0, stridePx = stride, count = 0))
        assertEquals(0, HomeBackToTopFocus.visibleIndex(scrollPx = 5000, stridePx = stride, count = -1))
    }

    @Test
    fun `用户没横向滚过就该落第一张`() {
        assertEquals(0, HomeBackToTopFocus.visibleIndex(scrollPx = 0, stridePx = stride, count = 20))
    }

    @Test
    fun `停在整步上时左边缘那张本来就完整可见`() {
        assertEquals(3, HomeBackToTopFocus.visibleIndex(scrollPx = 3 * stride, stridePx = stride, count = 20))
    }

    /**
     * 这条是本次改动的心脏：把半露的那张（下标 3）交出去，它仍在视口里被切着一截，
     * bringIntoView 会为了露出它把行再拖一步——签名照样变。只有挑「第一张完整可见」的，
     * 请求才是空操作。
     */
    @Test
    fun `停在半步上时跳过半露那张，取第一张完整可见的`() {
        assertEquals(4, HomeBackToTopFocus.visibleIndex(scrollPx = 3500, stridePx = stride, count = 20))
        assertEquals(1, HomeBackToTopFocus.visibleIndex(scrollPx = 1, stridePx = stride, count = 20))
    }

    @Test
    fun `滚到行尾时钳在最后一张，绝不返回一个没有卡的下标`() {
        assertEquals(4, HomeBackToTopFocus.visibleIndex(scrollPx = 9 * stride, stridePx = stride, count = 5))
        assertEquals(4, HomeBackToTopFocus.visibleIndex(scrollPx = 9 * stride + 700, stridePx = stride, count = 5))
    }

    /** 回归闸：这一行只要变回 0，就说明焦点又交给了第一张卡，本工单要治的毛病复发。 */
    @Test
    fun `滚过之后焦点绝不再交给第一张`() {
        val landed = HomeBackToTopFocus.visibleIndex(scrollPx = 6200, stridePx = stride, count = 20)
        assertEquals(7, landed)
    }

    @Test
    fun `第0张恒可请求，不依赖逐卡requester`() {
        // 第 0 张走页面层常备的 resumeFocusRequester（冷启动那条分支），它不等卡片登记
        assertEquals(0, HomeBackToTopFocus.requestableIndex(index = 0, hasPerCardRequester = false))
        assertEquals(0, HomeBackToTopFocus.requestableIndex(index = 0, hasPerCardRequester = true))
    }

    @Test
    fun `目标卡没备好requester时不动作，绝不回落第0张`() {
        // 回归闸：旧实现这里回落到 resumeFocusRequester，会把续播行拖回第 1 张（#361）
        assertNull(HomeBackToTopFocus.requestableIndex(index = 5, hasPerCardRequester = false))
    }

    @Test
    fun `目标卡备好requester时按原下标请求`() {
        assertEquals(7, HomeBackToTopFocus.requestableIndex(index = 7, hasPerCardRequester = true))
    }
}
