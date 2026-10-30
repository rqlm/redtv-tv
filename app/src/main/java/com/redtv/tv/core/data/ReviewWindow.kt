package com.redtv.tv.core.data

/**
 * 复查页的扫描窗口：把「哪些值得人看」和「这一轮看到了哪儿」分开算的纯函数。
 *
 * 为什么不是「一页 SQL + 页面自己算游标」：筛过之后，展示项和扫过的行不再是一批。
 * 游标必须落在**眼睛真正扫到的最后一行**上——落在展示项的最大时间上，夹在中间、
 * 被筛掉的普通新增就被永久压在游标下面；落在窗口之外，没扫过的行也会被替人翻篇。
 *
 * 窗口是升序的（`create_time ASC`），与 [ReviewItemDto.doubtful] 的判据无关，只负责取舍。
 */
internal object ReviewWindow {

    /**
     * 一窗最多扫多少行。查库时多取一行只为判断「窗后还有没有」，那一行不参与取舍，
     * 也绝不进游标——它没被看过。
     */
    const val SCAN_LIMIT = 1000

    /**
     * 查库取多少行。筛的时候要取满一窗，才谈得上「这一窗都看过了」；
     * 模型缺失时不筛、这一页就是全部展示项，多取 900 行只是白白推过游标。
     * 两条路都各多取一行判「窗后还有」，那一行不进取舍也不进游标。
     */
    fun queryLimit(modelMissing: Boolean, pageLimit: Int): Int =
        if (modelMissing) pageLimit + 1 else SCAN_LIMIT + 1

    data class Picked(
        val items: List<ReviewItemDto>,
        val scannedUntilMs: Long,
        val truncated: Boolean
    )

    /**
     * @param rows 升序的一窗原始行，最多 [SCAN_LIMIT]+1 条
     * @param pageLimit 这一页最多列几条
     * @param modelMissing 新模型未就位：不筛，退回「列出全部新增」（今天的行为）
     */
    fun pick(rows: List<ReviewItemDto>, pageLimit: Int, modelMissing: Boolean): Picked {
        val window = rows.take(SCAN_LIMIT)
        val picked = ArrayList<ReviewItemDto>(minOf(pageLimit, window.size))
        var examined = 0
        for (row in window) {
            examined++
            if (modelMissing || row.doubtful) {
                picked += row
                // 装满了就停：后面的行没被人看见，游标不许越过它们
                if (picked.size == pageLimit) break
            }
        }
        return Picked(
            items = picked,
            scannedUntilMs = if (examined == 0) 0L else window[examined - 1].collectedAt,
            truncated = examined < window.size || rows.size > SCAN_LIMIT
        )
    }
}
