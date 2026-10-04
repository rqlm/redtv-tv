package com.redtv.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.redtv.tv.core.spider.BackfillWorker
import com.redtv.tv.core.spider.CollectWorker

/**
 * 仅 debug 构建：adb 广播手动触发全量采集 / 片单回填，便于测试
 * 广播本身只入队 WorkManager 一次性任务后立即返回，避免 60s 广播超时导致 ANR
 * adb shell am broadcast -a com.redtv.tv.action.COLLECT
 * adb shell am broadcast -a com.redtv.tv.action.BACKFILL  （从头开始，重置游标）
 */
class DebugCollectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val wm = WorkManager.getInstance(context.applicationContext)
        when (intent?.action) {
            "com.redtv.tv.action.BACKFILL" -> {
                wm.enqueueUniqueWork(
                    BackfillWorker.WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<BackfillWorker>()
                        .setInputData(Data.Builder().putBoolean(BackfillWorker.KEY_RESET, true).build())
                        .build()
                )
                Log.i("DebugCollectReceiver", "已入队片单回填任务 ${BackfillWorker.WORK_NAME}（游标重置）")
            }
            else -> {
                wm.enqueueUniqueWork(
                    "debug-collect",
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<CollectWorker>().build()
                )
                Log.i("DebugCollectReceiver", "已入队一次性采集任务 debug-collect")
            }
        }
    }
}
