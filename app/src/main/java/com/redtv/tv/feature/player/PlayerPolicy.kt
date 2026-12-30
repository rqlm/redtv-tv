package com.redtv.tv.feature.player

/**
 * 换线路策略参数集中配置。
 *
 * 原先这些值散落在 PlayerViewModel 里作为私有字面量，
 * 想在线上按源/环境差异化调整、或复用同一套退避逻辑时难以中心配置，
 * 现在收敛到一处，默认值与既有行为完全一致。
 */
data class PlayerPolicy(
    /** 同一线路降权上报的节流窗（毫秒），与 LocalRepository 内 reportLineFail 的时间窗配套 */
    val lineFailReportCooldownMs: Long = 30_000L,
    /** 线路退避基数（30 秒）。冷却到期仍需等稳定播放或用户重试才能再选同一条线。 */
    val lineFailBackoffBaseMs: Long = 30_000L,
    /** 线路退避上限：单线路封顶这些毫秒（5 分钟） */
    val lineFailBackoffMaxMs: Long = 300_000L,
) {
    companion object {
        /** 行为与线上既有字面量一致的一份默认策略 */
        val DEFAULT = PlayerPolicy()
    }
}
