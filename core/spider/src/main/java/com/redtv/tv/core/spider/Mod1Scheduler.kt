package com.redtv.tv.core.spider

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/**
 * 补判工单的排布判据：只排一次，完成标记落盘后不再排。
 * 用 KEEP 而不是 REPLACE：并发触发时后来者直接丢弃，绝不叠两条链抢同一个游标。
 */
object Mod1Scheduler {

    fun scheduleIfNeeded(context: Context) {
        // 文件名与键都从 Service 的常量取：两处各写一份字面量，抄错就变成"完成标记写了没人读"，每次启动都重排
        val prefs = context.getSharedPreferences(Mod1BackfillService.PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(Mod1BackfillService.KEY_DONE, false)) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            Mod1BackfillWorker.WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<Mod1BackfillWorker>().build()
        )
    }
}
