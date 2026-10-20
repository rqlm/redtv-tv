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
     */
    fun visibleIndex(scrollPx: Int, stridePx: Int, count: Int): Int {
        if (count <= 0 || stridePx <= 0) return 0
        val leftmost = scrollPx / stridePx
        // 半步上停着时，左边缘那张被切了一截，把它交出去等于让行再拖一步；跳过去取下一张
        val first = if (scrollPx % stridePx == 0) leftmost else leftmost + 1
        return first.coerceIn(0, count - 1)
    }
}
