package com.redtv.tv.core.spider

/**
 * 采集节奏策略：原先散落在 [CollectorService] 里的延迟/采样/退避字面量收敛到这里集中可配。
 * 默认值与线上既有行为完全一致，仅在需要差异化配置（如压测、弱网源）时由调用方注入，
 * 不得在只读路线上改默认值（红线：功能不变）。
 */
data class CollectorPolicy(
    /** 空页复核的单次等待（看片时让路的延长档）：连续两次空页才判底，两次之间等多久 */
    val emptyPageRecheckDelayMs: Long = 500L,
    /** 看片时空页复核的等待：用户在看片，复核这几百毫秒也要让路 */
    val emptyPageRecheckWatchingMs: Long = 1_500L,
    /** 页间延迟：每 [pageIntervalEveryNPages] 页等一次，避免连续请求打爆源站 */
    val pageIntervalDelayMs: Long = 500L,
    /** 看片时页间延迟：一律等，不再按页数取模 */
    val pageIntervalWatchingMs: Long = 1_500L,
    /** 页间延迟的触发间隔：第 10、20、30… 页等一次 */
    val pageIntervalEveryNPages: Int = 10,
    /** 采样日志条数：每源前 N 个视频打印 playUrl 状态（只留主机） */
    val sampleLogCount: Int = 3,
    /** 源站连续失败退避基数：每多失败一次退避翻倍的起点 */
    val siteFailBackoffBaseMs: Long = 30_000L,
    /** 源站连续失败退避上限：一小时后不再加长 */
    val siteFailBackoffMaxMs: Long = 60 * 60 * 1_000L,
) {
    companion object {
        val DEFAULT = CollectorPolicy()
    }
}
