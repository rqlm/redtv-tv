package com.redtv.tv.core.spider

/**
 * 分页边界。单独拿出来是为了把"采完了"和"撞到我们自己设的天花板"这两件事钉在单测里——
 * 上限以下静默 break 的话，缺的那几百部片不会在任何地方留下痕迹，只会让人以为片库就这么大。
 */
internal object PageWindow {

    /**
     * 硬保险：只用来治接口乱报深度（实测 19 站最大自报 2,089 页），不是给正常分类用的窗口。
     * 分类的真实深度按接口自报的 pagecount 走，用户裁定①「采集窗口按接口的最大来」。
     */
    const val HARD_PAGE_CAP = 5000

    /** 全站最新混排（t=0）沿用既有窗口，本次不跟着族放开 */
    const val SITE_FEED_PAGES = 200

    /** 单页请求次数（含首次）：一次网络抖动就让整个分类剩下的页全丢掉，代价是缺一大截内容 */
    const val ATTEMPTS = 3

    private const val RETRY_BACKOFF_MS = 500L

    /** 第 attempt 次重试前歇多久（attempt 从 1 开始）：递增退避，不给正在抖动的源连环追打 */
    fun backoffMs(attempt: Int): Long = RETRY_BACKOFF_MS * attempt

    /**
     * 这个分类这一轮最多跑几页。返回 0 表示一页都不该要。
     *
     * [pageCount] 的三种口径不能混：
     * - 0 = 接口明说这个分类是空的。实测 19 站的「战争片」全是 0 页，父类「电视剧/连续剧」14/19 站也是 0。
     *   把 0 当"未知"按硬保险去铺，等于对一堆空分类连打几千次注定为空的请求。
     * - 负数 = 接口压根没报总页数，可能有内容只是没说，只能按各自上限铺。
     * - 正数 = 接口自报的深度，族分类照它走（封顶硬保险），全站混排照 200 走。
     */
    fun pageLimit(typeId: Int, pageCount: Int): Int = when {
        pageCount == 0 -> 0
        CategoryScope.isSiteFeed(typeId) ->
            if (pageCount < 0) SITE_FEED_PAGES else minOf(SITE_FEED_PAGES, pageCount)
        pageCount < 0 -> HARD_PAGE_CAP
        else -> minOf(HARD_PAGE_CAP, pageCount)
    }

    /**
     * 没有时间基准（水位线抬不起来）时这一类最多跑几页。
     *
     * 源不给 `vod_time` 就判不了"什么是新的"，增量档永远收不了手——这时照 [pageLimit] 的接口深度铺，
     * 等于每轮把几千页重翻一遍。回落到全站混排那 200 页的头部窗口：比接口深度少，但和今天一样不白跑。
     */
    fun headWindow(typeId: Int, pageCount: Int): Int = minOf(pageLimit(typeId, pageCount), SITE_FEED_PAGES)

    /**
     * 是不是被我们自己的闸收住了。[finishedPage] 是刚采完的那一页。
     *
     * 接口报了深度时要求"还没到接口说的最后一页"才算截断：族分类的深度就是接口说的数，
     * 跑到第 pagecount 页是采完了，不是被卡住；乱报的大数也不能反过来把采完的说成没采完——
     * 那时只有真跑到硬保险那一站才算。
     */
    fun hitCap(typeId: Int, finishedPage: Int, pageCount: Int): Boolean {
        val limit = pageLimit(typeId, pageCount)
        if (limit == 0 || finishedPage < limit) return false
        return pageCount < 0 || finishedPage < pageCount
    }
}
