package com.redtv.tv.core.spider

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.WorkerFactory
import androidx.work.workDataOf
import com.redtv.tv.core.util.NetworkMonitor
import java.util.Calendar

/**
 * WorkManager Worker：每日凌晨 4:00 执行全量采集
 */
class CollectWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!NetworkMonitor.currentOnline()) {
            android.util.Log.i("CollectWorker", "当前无网络，稍后重试")
            return Result.retry()
        }
        return try {
            val collector = CollectorService(applicationContext)
            val result = collector.collectAll()

            when {
                result.error == CollectorService.ERR_IN_PROGRESS -> Result.retry()
                // 逐源异常在 collectAll 内部被吞掉，扫描数为 0 说明所有源都没抓到：按失败重试，不再假成功
                result.error != null -> Result.failure()
                result.scanned == 0 -> {
                    android.util.Log.w("CollectWorker", "所有采集源均无响应，稍后重试")
                    Result.retry()
                }
                else -> {
                    // 将结果存入 Data 供 UI 查询
                    val outputData = workDataOf(
                        "scanned" to result.scanned,
                        "newVideos" to result.newVideos,
                        "duplicates" to result.duplicates,
                        "newLines" to result.newLines,
                        "rejected" to result.rejected
                    )
                    Result.success(outputData)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Result.retry()
        }
    }
}

/**
 * 片单回填 Worker：分批执行，单批超时前保存游标并自动续排下一批
 */
class BackfillWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val reset = inputData.getBoolean(KEY_RESET, false)
            if (reset) TargetBackfillService.resetCursor(applicationContext)

            val service = TargetBackfillService(applicationContext)
            val batch = service.runBatch()
            if (!batch.done) {
                WorkManager.getInstance(applicationContext).enqueue(
                    OneTimeWorkRequestBuilder<BackfillWorker>().build()
                )
            }
            Result.success(workDataOf("cursor" to batch.cursor, "total" to batch.total))
        } catch (e: Exception) {
            e.printStackTrace()
            Result.retry()
        }
    }

    companion object {
        const val KEY_RESET = "reset"
    }
}

/**
 * 自定义 WorkerFactory（支持依赖注入）
 */
class CollectWorkerFactory : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        parameters: WorkerParameters
    ): CoroutineWorker? {
        return when (workerClassName) {
            CollectWorker::class.java.name -> CollectWorker(appContext, parameters)
            BackfillWorker::class.java.name -> BackfillWorker(appContext, parameters)
            else -> null
        }
    }
}

/**
 * 计算到下一个凌晨 4:00 的延迟毫秒数
 */
fun calculateNextCollectDelay(): Long {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 4)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (before(now)) add(Calendar.DAY_OF_YEAR, 1)
    }
    return target.timeInMillis - now.timeInMillis
}
