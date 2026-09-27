package com.redtv.tv.core.spider

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/**
 * 采集触发口：不再固定凌晨 4 点跑，改成"用户看得稳了才顺手采集"。
 * 两次采集至少间隔 6 小时，同一时刻只会有一张工单在排。
 */
object CollectScheduler {

    private const val WORK_NAME = "idle_collect"
    private const val PREFS = "collect"
    private const val KEY_LAST = "last_collect_at"
    private const val MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L

    fun scheduleIfIdle(context: Context) {
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST, 0L)
        if (System.currentTimeMillis() - last < MIN_INTERVAL_MS) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CollectWorker>().build()
        )
    }

    fun onCollectFinished(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST, System.currentTimeMillis())
            .apply()
    }
}
