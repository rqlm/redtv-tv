package com.redtv.tv.core.data

/**
 * 观看进度上的两条判据。做成纯函数是为了让"看完"这个口径在首页过滤和设置页列表里只有一份实现，
 * 也才测得到——LocalRepository 要 Context，JVM 单测碰不了。
 */
internal object WatchProgressRules {

    /** 首页「继续观看」最多展示几条：用户口径"历史记录只保留最近的二十个影视" */
    const val CONTINUE_WATCH_LIMIT = 20

    /** 展示前先扫这么多条进度：进度行里会有已下架、取不到卡片因而掉条的，窗口开太窄凑不满 20 条 */
    const val CONTINUE_WATCH_SCAN = 60

    private const val FINISHED_RATIO_PERCENT = 85

    /**
     * 看到最后一集、且这一集看过 85% 才算看完。
     * durationSec 在 Media3 取不到时长时会被写成 0（`PlayerScreen.reportWatched` 的 coerceAtLeast(0)），
     * episodeCount 在该条目线路全被判死时也是 0——两个 0 相除会把"根本没播起来"误判成看完，必须挡在门口。
     */
    fun isFinished(episodeIndex: Int, episodeCount: Int, positionSec: Int, durationSec: Int): Boolean =
        durationSec > 0 && episodeCount > 0 && episodeIndex >= episodeCount &&
            positionSec * 100 >= durationSec * FINISHED_RATIO_PERCENT

    /**
     * 一栏里剔掉已看完的那一步。
     *
     * 判完不另起炉灶：用的还是上面那条 `isFinished`，集数取卡片自带的 episodeCount
     * （与设置页「已看完」同一列 SQL 投影），所以"这里被剔掉的那一部"和"那里被列为看完"必然是同一批。
     * 进度行一条不删——看完的只是从首页挪进设置页。
     */
    fun hideFinished(rows: List<VideoBriefDto>, pointsByVideo: Map<Long, WatchPoint>): List<VideoBriefDto> =
        rows.filterNot { row ->
            val point = pointsByVideo[row.id]
            point != null && isFinished(point.episodeIndex, row.episodeCount, point.positionSec, point.durationSec)
        }

    /**
     * 首页三栏（轮播 / 最新入库 / 全部影视）过同一道看完过滤。
     *
     * DEF-Q2B 的缺陷形态正是"某一栏漏过"——三栏各自在 LocalRepository 里手写这一步，
     * 加一栏就少一栏。收成这一个入口后，"某一栏没接上"只剩一处可能，
     * 而 HomeFinishedFilterTest 逐栏断言，漏哪栏红哪栏。
     * 「继续观看」按 2026-10-18 裁定要留看完的条目，所以它不进这里。
     */
    fun hideFinishedInHome(home: HomeScreenDto, pointsByVideo: Map<Long, WatchPoint>): HomeScreenDto =
        home.copy(
            featured = hideFinished(home.featured, pointsByVideo),
            latest = hideFinished(home.latest, pointsByVideo),
            allVideos = hideFinished(home.allVideos, pointsByVideo)
        )

    /**
     * 首页「继续观看」那一栏：只按最近顺序留 20 部，看完的**不**挑出去。
     *
     * 2026-10-18 裁定「已看完的剧可以在继续观看栏显示，只有遵循继续观看的规则就行」，
     * 并明确「保留哪些规则、徽标要不要改『已看完 第N集』这二个都不要改」——
     * 所以这里只去掉 `filterNot { finished }` 这一步：位次、上限、续播点、卡片徽标文案全照旧。
     */
    fun continueWatch(items: List<ProgressItemDto>): List<ProgressItemDto> =
        items.take(CONTINUE_WATCH_LIMIT)

    /**
     * 片尾该补落的那一对数（positionSec to durationSec）：把位置写成时长本身，
     * 这样 `isFinished` 一定拿到 100%，「看到片尾即算看完」不再依赖周期上报是否恰好撞过 85%。
     * 时长拿不到时返回 null——写 0/0 既判不成看完，还会把已有的真实续播点冲没。
     */
    fun endOfSeriesPoint(durationSec: Int): Pair<Int, Int>? =
        if (durationSec > 0) durationSec to durationSec else null

    /** 一行进度里判"看完"要用的三个数：不引 Room 实体，纯函数才测得动 */
    data class WatchPoint(
        val episodeIndex: Int,
        val positionSec: Int,
        val durationSec: Int
    )
}
