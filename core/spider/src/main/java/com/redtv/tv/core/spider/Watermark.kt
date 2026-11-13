package com.redtv.tv.core.spider

/**
 * 「站×分类」的时间水位线：记住这一类已经铺到过多新的片子，下一轮只翻头部。
 *
 * 不用页号记账的原因（取证结论 A，15 站三页连采）：列表严格按 `vod_time` 倒序，源站一插新片整列就往下移，
 * "第 37 页采过了"第二天指向的是另一批内容，头部新片会永久漏采。水位线记的是时间，与页号无关。
 */
data class Watermark(
    val siteId: Long,
    val typeId: Int,
    /** 源站分类名。typeId 只是编号，可能被改挂到别的分类上；名字不同就重铺（见 [isStale]） */
    val categoryName: String,
    /** 已覆盖到的最新一条的源站时间（epoch millis）。比它新的一定没采过，比它旧的不必再翻 */
    val newestSeenMs: Long,
    /** true 表示整类已按接口自报的深度铺到底；false 表示下一段还要继续铺深度 */
    val deepDone: Boolean
) {
    companion object {
        /** 深采（首轮或重铺）跑到底后建的水位线：深度已付清，之后只做头部增量 */
        fun forDeepPass(siteId: Long, typeId: Int, categoryName: String, newestSeenMs: Long) =
            Watermark(siteId, typeId, categoryName, newestSeenMs, deepDone = true)

        fun isStale(prev: Watermark, categoryName: String): Boolean = prev.categoryName != categoryName

        /**
         * 一页条目对水位线的判定。
         *
         * `<= prev` 的条目（同秒）留着重碰：入库按 vod_id 幂等，多碰不写坏库；只用 `<` 卡会漏掉同一秒里没采到的那条。
         * 零时间（源不给 `vod_time` 或读不懂）不能当"很老"，否则会把整类误判成已覆盖。
         */
        fun decide(itemTimesMs: List<Long>, prev: Long): PageDecision {
            val times = itemTimesMs.filter { it > 0L }
            if (times.isEmpty()) return PageDecision(stop = false, timeUnknown = true, newestMs = 0L)
            return PageDecision(stop = times.any { it <= prev }, newestMs = times.max())
        }

        /** 推进后的水位线；时间只增不减，深度状态沿用上一轮 */
        fun advance(decision: PageDecision, prev: Watermark?): Watermark {
            val newest = maxOf(prev?.newestSeenMs ?: 0L, decision.newestMs)
            return (prev ?: Watermark(0L, 0, "", newest, deepDone = false)).copy(newestSeenMs = newest)
        }
    }
}

/** 一页对水位线的判定：要不要收手、这一页最新的时刻、这一页压根没时间字段 */
data class PageDecision(
    val stop: Boolean = false,
    val timeUnknown: Boolean = false,
    val newestMs: Long = 0L
)
