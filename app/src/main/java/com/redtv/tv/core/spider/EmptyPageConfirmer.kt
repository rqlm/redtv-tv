package com.redtv.tv.core.spider

/**
 * 空页判底确认。CMS 偶发一页空响应（限流、瞬断）不等于真的翻到页底：
 * 判底会把水位线的 deepDone 落成 true，这个分类以后只做增量，缺的那一截再也不会补。
 * 第一次空页要求同页再探，连续两次空页才认底；中间拿到任何内容就重新计数。
 *
 * 一个实例只管一个分类：跨分类复用会把上一类的尾空页记成下一类的第一次。
 */
internal class EmptyPageConfirmer {

    private var pendingEmpty = false

    /** 返回 true = 连续两次空页，可以判底；false = 这一次还要再探同一页 */
    fun onEmptyPage(): Boolean {
        if (pendingEmpty) return true
        pendingEmpty = true
        return false
    }

    /** 拿到非空页：空页计数归零 */
    fun onItems() {
        pendingEmpty = false
    }
}
