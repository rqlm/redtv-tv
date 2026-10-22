package com.redtv.tv.feature.home

/**
 * 首页「回到顶部」那一下，焦点该交给继续观看行的哪一张卡。
 *
 * 判据只有一个来源：横向滚动位 + 一格步长。为什么不继续交给第一张卡——见
 * HomeBackToTopFocusTest 顶部引的 R5③ 补测：第一张卡这时在视口左侧外，
 * 焦点系统会对它做 bringIntoView，整行被拖回第 1 张。把焦点交给已经完整可见的那张，
 * bringIntoView 是空操作，横向位自然保住。
 *
 * 这里只算"该给哪一张"，怎么滚、怎么要焦点留给 HomeScreen。
 */
internal object HomeBackToTopFocus {

    /**
     * @param scrollPx 继续观看行当前的横向滚动位（ScrollState.value）
     * @param stridePx 一张卡的步长（卡宽 + 卡间距），没量出来时传 0 或负数
     * @param count 该行卡片张数
     * @return 要聚焦的下标，恒在 0..count-1 内；量不到步长或行是空的下 0
     *         （下 0 就是改造前的行为，用户没横向滚过时两条路本来重合）
     *
     * 这四条（整步取商、非整步 +1、钳在 0..count-1、量不到步长或空行回 0）的规范出处就是本函数
     * + HomeBackToTopFocusTest，工单 #361 只是入口、不作判据出处；
     * 设备侧读数与"判据为什么换代"见
     * docs/superpowers/specs/evidence/2026-10-20-r361-backtotop-hscroll/README.md（一、二节）。
     */
    fun visibleIndex(scrollPx: Int, stridePx: Int, count: Int): Int {
        if (count <= 0 || stridePx <= 0) return 0
        val leftmost = scrollPx / stridePx
        // 半步上停着时，左边缘那张被切了一截，把它交出去等于让行再拖一步；跳过去取下一张
        val first = if (scrollPx % stridePx == 0) leftmost else leftmost + 1
        return first.coerceIn(0, count - 1)
    }

    /**
     * 回顶那一下该向第几张卡要焦点；返回 null 表示**该下标的 requester 没备好，不动作**。
     *
     * 下标 0 恒可要：它走页面层常备的 `resumeFocusRequester`（冷启动那条分支），不等卡片登记。
     * 其余下标依赖该卡被组合时登记的逐卡 requester——拿不到时绝不能回落到第 0 张：
     * 那正是 #361 里 bringIntoView 把续播行拖回首张的路径。调用方改为只记一条 warn，
     * 让"静默复发"变成"可观测的不动作"。
     */
    fun requestableIndex(index: Int, hasPerCardRequester: Boolean): Int? =
        if (index == 0 || hasPerCardRequester) index else null
}
