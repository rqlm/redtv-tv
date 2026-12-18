package com.redtv.tv.core.spider

/**
 * 源站连续失败冷却（远端引入）：失败过的源站按线性退避跨轮跳过，避免每轮反复撞同一挂站点。
 *
 * 2026-12-18 从 [CollectorService] 私有嵌套类抽出为独立 internal 类（P3 管线拆分）：
 * 退避是纯状态计算，抽出来后可直接单测，CollectorService 只保留"何时记失败/清失败"的编排。
 */
internal class SiteRetryState(
    var consecutiveFailures: Int = 0,
    var nextRetryAtMs: Long = 0L,
    var lastFailureType: String? = null,
    private val backoffBaseMs: Long,
    private val backoffMaxMs: Long,
) {
    /** 记一次失败：连续失败 +1，下次重试时间 = now + min(base × 次数, 上限) */
    fun recordFailure(now: Long, failureType: String) {
        consecutiveFailures += 1
        lastFailureType = failureType
        val backoffMs = minOf(backoffBaseMs * consecutiveFailures, backoffMaxMs)
        nextRetryAtMs = now + backoffMs
    }

    /** 一次成功/干净收尾：清空失败计数与冷却 */
    fun reset() {
        consecutiveFailures = 0
        nextRetryAtMs = 0L
        lastFailureType = null
    }
}
