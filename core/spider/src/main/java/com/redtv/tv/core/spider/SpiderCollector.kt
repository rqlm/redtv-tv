package com.redtv.tv.core.spider

import android.content.Context
import com.redtv.tv.core.data.CollectReport
import com.redtv.tv.core.data.CollectReportVerdict
import com.redtv.tv.core.data.CollectorPort

/**
 * [CollectorPort] 的实现（M6 接口反转）：数据初始化只要这轮采集的总账，
 * CollectResult 里的逐源明细（SiteOutcome/断点游标）不外泄给 core.data。
 */
object SpiderCollector : CollectorPort {

    override suspend fun collectAll(context: Context): CollectReport {
        val r = CollectorService(context).collectAll()
        return CollectReport(
            newVideos = r.newVideos,
            newLines = r.newLines,
            error = r.error,
            paused = r.pausedCursor != null,
            verdict = when (r.verdict) {
                CollectVerdict.NO_SOURCE -> CollectReportVerdict.NO_SOURCE
                CollectVerdict.ALL_FAILED -> CollectReportVerdict.ALL_FAILED
                CollectVerdict.PARTIAL -> CollectReportVerdict.PARTIAL
                CollectVerdict.ALL_OK -> CollectReportVerdict.ALL_OK
            },
            siteSummary = CollectOutcome.summary(r.siteOutcomes),
        )
    }
}
