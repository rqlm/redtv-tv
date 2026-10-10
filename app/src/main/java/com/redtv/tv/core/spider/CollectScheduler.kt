package com.redtv.tv.core.spider

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * 采集触发口：不再固定凌晨 4 点跑，改成"用户看得稳了才顺手采集"。
 * 完整一轮至少间隔 6 小时，同一时刻只会有一张工单在排。
 * 一轮装不进一个工单（系统对单个 job 有 600 秒硬限时），跑不完的段之间靠这里存的断点接续，见 CollectRound。
 */
object CollectScheduler {

    private const val WORK_NAME = "idle_collect"
    private const val PREFS = "collect"
    private const val KEY_LAST = "last_collect_at"
    private const val MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L

    /** 上一轮只采成了一半（有源挂了）：6 小时闸门按"这轮干净"才成立，缺的那截要早点补 */
    private const val KEY_PARTIAL = "last_collect_partial"
    private const val CATCH_UP_INTERVAL_MS = 30 * 60 * 1000L

    /** 一轮采集跨段的中间态（跑完哪些源、正在跑的那半截停在第几页）：整轮跑完即清空 */
    private const val KEY_ROUND = "round_state"

    fun scheduleIfIdle(context: Context) {
        val prefs = prefs(context)
        val interval = if (prefs.getBoolean(KEY_PARTIAL, false)) CATCH_UP_INTERVAL_MS else MIN_INTERVAL_MS
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST, 0L) < interval) return
        enqueue(context)
    }

    /**
     * 本段用完预算、断点已经落盘，接着排下一段。
     *
     * 这里绕过 6 小时闸门：闸门管的是"要不要开新的一轮"，而这一轮根本没跑完。
     * 用的是同一个唯一工单名，所以由 Worker 触发时它会处于运行中、KEEP 直接丢弃——
     * 那种情况下的续跑由 Worker 返回 retry 负责；由首启初始化触发时没有运行中的工单，这一排才生效。
     */
    fun scheduleNextSegment(context: Context) = enqueue(context)

    /**
     * 段与段之间的间隔。工单只有"重跑"这一条续跑通道（同一张唯一工单运行中再排是丢弃，
     * 不是新增），所以退避策略被两种用途共用：段间接续要的是"固定且短"，
     * 而默认的指数退避从 30 秒起逐次翻倍——一轮要跑六段，等到后面几段时黄花菜都凉了。
     * 代价是"所有源都挂了"也变成每分钟试一次：那种时候网络是通的、源在抖，
     * 快速再试正是想要的（挂了半轮的补采闸门本来就定在半小时）。
     */
    private const val RETRY_BACKOFF_SECONDS = 60L

    private fun enqueue(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CollectWorker>()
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
