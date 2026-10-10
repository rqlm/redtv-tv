package com.redtv.tv.core.spider

/**
 * 分页边界。单独拿出来是为了把"采完了"和"撞到我们自己设的天花板"这两件事钉在单测里——
 * 上限以下静默 break 的话，缺的那几百部片不会在任何地方留下痕迹，只会让人以为片库就这么大。
 */
internal object PageWindow {

    /**
     * 单个分类最多跑这么多页。原先是硬编码在循环里的 50，且触顶时不留痕：
     * 大源的一个热门分类能排到几百页，50 页正好卡在内容中间。
     */
    const val MAX_PAGES = 200

    /** 单页请求次数（含首次）：一次网络抖动就让整个分类剩下的页全丢掉，代价是缺一大截内容 */
    const val ATTEMPTS = 3

    private const val RETRY_BACKOFF_MS = 500L

    /** 第 attempt 次重试前歇多久（attempt 从 1 开始）：递增退避，不给正在抖动的源连环追打 */
    fun backoffMs(attempt: Int): Long = RETRY_BACKOFF_MS * attempt

    /**
     * 是不是被上限截断了。[finishedPage] 是刚采完的那一页，[pageCount] 是源报的总页数。
     *
     * 源没给总页数（<=0）时返回 false：那种情况由 pageCountUnknown 单独报，
     * 别把"不知道有多少页"混写成"被我们卡住了"。
     */
    fun hitCap(finishedPage: Int, pageCount: Int): Boolean =
        pageCount > 0 && finishedPage >= MAX_PAGES && finishedPage < pageCount
}
