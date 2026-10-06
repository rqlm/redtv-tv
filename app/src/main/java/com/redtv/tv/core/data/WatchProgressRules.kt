package com.redtv.tv.core.data

/**
 * 观看进度上的两条判据。做成纯函数是为了让"看完"这个口径在首页过滤和设置页列表里只有一份实现，
 * 也才测得到——LocalRepository 要 Context，JVM 单测碰不了。
 */
internal object WatchProgressRules {

    /** 首页「继续观看」最多展示几条：用户口径"历史记录只保留最近的二十个影视" */
    const val CONTINUE_WATCH_LIMIT = 20

    /** 展示前先扫这么多条进度：看完的要被挑出去，窗口开太窄会凑不满 20 条 */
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
}
