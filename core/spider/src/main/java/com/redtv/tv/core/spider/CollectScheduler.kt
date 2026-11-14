package com.redtv.tv.core.spider

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.redtv.tv.core.data.CollectSchedulePort
import java.util.concurrent.TimeUnit

/**
 * 采集触发口：不再固定凌晨 4 点跑，改成"用户看得稳了才顺手采集"。
 * 完整一轮至少间隔 6 小时，同一时刻只会有一张工单在排。
 * 一轮装不进一个工单（系统对单个 job 有 600 秒硬限时），跑不完的段之间靠这里存的断点接续，见 CollectRound。
 *
 * 实现 [CollectSchedulePort]：播放页只认 `core:data` 的端口，不再直接引用本 object（AR-03）。
 */
object CollectScheduler : CollectSchedulePort {

    private const val WORK_NAME = "idle_collect"
    private const val PREFS = "collect"
    private const val KEY_LAST = "last_collect_at"
    private const val MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L

    /** 上一轮只采成了一半（有源挂了）：6 小时闸门按"这轮干净"才成立，缺的那截要早点补 */
    private const val KEY_PARTIAL = "last_collect_partial"
    private const val CATCH_UP_INTERVAL_MS = 30 * 60 * 1000L

    /** 一轮采集跨段的中间态（跑完哪些源、正在跑的那半截停在第几页）：整轮跑完即清空 */
    private const val KEY_ROUND = "round_state"

    override fun scheduleIfIdle(context: Context) {
        val prefs = prefs(context)
        val interval = if (prefs.getBoolean(KEY_PARTIAL, false)) CATCH_UP_INTERVAL_MS else MIN_INTERVAL_MS
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST, 0L) < interval) return
        enqueue(context)
    }

    /**
     * 本段用完预算、断点已经落盘，由首启初始化这条口接着排下一段。
     *
     * 这里绕过 6 小时闸门：闸门管的是"要不要开新的一轮"，而这一轮根本没跑完。
     * 只服务"没有运行中的工单"的场景；由 Worker 触发时它会处于运行中，KEEP 直接丢弃——
     * 那种情况的续跑由 Worker 自己调 [continuePausedRound] 负责。
     */
    fun scheduleNextSegment(context: Context) = enqueue(context)

    /**
     * 段间接续的固定间隔。WorkManager 的退避策略只有 LINEAR / EXPONENTIAL 两种，没有"固定间隔"；
     * LINEAR 按"这张工单第几次重试"逐次拉长——深采一轮上百段时，光段间隔就能从 60 秒堆到几十小时
     * （v0.4.68 前的实测：89→120→180→240……，整轮从约 9 小时拖成约 4 天）。
     * 所以段间接续不走退避：跑完一段由 Worker 排一张替换工单（REPLACE + initialDelay），
     * 间隔恒定，顺带把重试次数清零。退避规格只剩"离线 / 全失败"这类真·重试兜底。
     */
    private const val SEGMENT_RESTART_DELAY_SECONDS = 60L

    private const val RETRY_BACKOFF_SECONDS = 60L

    /** 续排规格版本。v0.4.68 把段间接续从"线性退避"改成"固定间隔替换工单"，记 1——规格以后每动一次 +1 */
    internal const val BACKOFF_VERSION = 1L
    private const val KEY_BACKOFF_VERSION = "backoff_version"

    internal fun needsBackoffMigration(storedVersion: Long): Boolean = storedVersion < BACKOFF_VERSION

    /**
     * 本段跑完预算，由 Worker 自己把下一段排上。
     *
     * 必须 REPLACE：调用时本工单还在运行，KEEP 会把它当成"已有同一工单"丢掉，链就断了。
     * 替换会把整个 WorkSpec 换新、重试计数归零——段间隔因此不随段数增长。
     */
    fun continuePausedRound(context: Context) =
        enqueue(context, ExistingWorkPolicy.REPLACE, SEGMENT_RESTART_DELAY_SECONDS)

    /**
     * 一次性迁移：老工单眼下带着线性退避的等待（可能已被前几十段推成几十分钟），
     * 而且只有等它自己跑完一段才会换上新机制。开机顺手替换掉：
     * 有半轮断点就立刻续跑；没有就不补排（开新轮走播放稳定期那条老路，不在这里抢跑）。
     */
    fun migrateBackoffIfNeeded(context: Context) {
        val prefs = prefs(context)
        if (!needsBackoffMigration(prefs.getLong(KEY_BACKOFF_VERSION, 0L))) return
        if (loadRound(context) != null) {
            enqueue(context, ExistingWorkPolicy.REPLACE)
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
        prefs.edit().putLong(KEY_BACKOFF_VERSION, BACKOFF_VERSION).apply()
    }

    private fun enqueue(
        context: Context,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
        initialDelaySeconds: Long = 0L
    ) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            policy,
            OneTimeWorkRequestBuilder<CollectWorker>()
                .setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
        )
    }

    /**
     * @param partial 这一轮是否留有失败的源。true 时把补采窗口缩短到半小时——
     * 失败的源不该等到下一个 6 小时才有第二次机会，也不该靠反复重试同一张工单来追。
     */
    fun onCollectFinished(context: Context, partial: Boolean) {
        prefs(context).edit()
            .putLong(KEY_LAST, System.currentTimeMillis())
            .putBoolean(KEY_PARTIAL, partial)
            .apply()
    }

    /** 断点读不懂 / 没有断点都返回 null，调用方按"整轮重开"处理 */
    fun loadRound(context: Context): RoundState? = RoundStateCodec.decode(prefs(context).getString(KEY_ROUND, null))

    fun saveRound(context: Context, state: RoundState) {
        prefs(context).edit().putString(KEY_ROUND, RoundStateCodec.encode(state)).apply()
    }

    fun clearRound(context: Context) {
        prefs(context).edit().remove(KEY_ROUND).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
