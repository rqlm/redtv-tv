package com.redtv.tv.core.data

/**
 * 复查页的分页窗口：只负责「这一页是哪几条、游标推到哪儿」。
 *
 * 谁该进队列已经由 SQL 判完（`mod1_state = 2`），这里不再二次筛：
 * 筛在这一层的代价是展示项和扫过的行变成两批，游标要么越过没看过的行，要么被压在
 * 被筛掉的行下面（DEF-R-A）。窗口升序（`create_time ASC, id ASC`），多取一行只为判断页后还有没有。
 */
internal object ReviewWindow {

    /** 查库取多少行：多取一行判「页后还有」，那一行不展示、也不进游标——它没被看过 */
    fun queryLimit(pageLimit: Int): Int = pageLimit + 1

    data class Picked(
        val items: List<ReviewItemDto>,
        val scannedUntil: ReviewPosition?,
        val truncated: Boolean
    )

    /**
     * @param rows 升序的一页原始行，最多 [pageLimit]+1 条
     * @param pageLimit 这一页最多列几条
     */
    fun pick(rows: List<ReviewItemDto>, pageLimit: Int): Picked {
        val items = rows.take(pageLimit)
        return Picked(
            items = items,
            scannedUntil = items.lastOrNull()?.let { ReviewPosition(it.collectedAt, it.videoId) },
            truncated = rows.size > pageLimit
        )
    }
}
