package com.redtv.tv.core.spider

import android.content.Context
import android.os.Process
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.WorkerFactory
import androidx.work.workDataOf
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CancellationException

/**
 * WorkManager Worker：播放稳定期顺带执行的全量采集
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
        // 采集线程降到后台优先级，解码和 UI 线程抢 CPU 时永远让路。
        // 退出前必须还原：这是 WorkManager 复用的线程池线程，不还原就把 BACKGROUND 档带给同池的回填 Worker
        val previousPriority = Process.getThreadPriority(Process.myTid())
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        return try {
            val collector = CollectorService(applicationContext)
            val result = collector.collectAll()

            when {
                result.error == CollectorService.ERR_IN_PROGRESS -> Result.retry()
                // 配置性错误（无可用采集源）不是重试能救的：也要落时间戳，否则每次播放稳定 30s 都会重排一张工单去撞
                result.error != null -> {
                    CollectScheduler.onCollectFinished(applicationContext)
                    Result.failure()
                }
                // 逐源异常在 collectAll 内部被吞掉，扫描数为 0 说明所有源都没抓到：按失败重试，不再假成功
                result.scanned == 0 -> {
                    android.util.Log.w("CollectWorker", "所有采集源均无响应，稍后重试")
                    Result.retry()
                }
                else -> {
                    CollectScheduler.onCollectFinished(applicationContext)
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
        } catch (e: CancellationException) {
            throw e // 工单被取消（如用户退到后台被系统停）：不是失败，交回 WorkManager 判定
        } catch (e: Exception) {
            android.util.Log.e("CollectWorker", "采集异常，稍后重试", e)
            Result.retry()
        } finally {
            Process.setThreadPriority(previousPriority)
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
            if (batch.deferred) {
                // 写闸被采集占着：本批一片没动，退避重试即可，续排下一批会变成空转叠链
                android.util.Log.i("BackfillWorker", "写闸忙，回填让路，稍后重试")
                return Result.retry()
            }
            if (!batch.done) {
                // 唯一工单：并发触发时后来者直接丢弃，否则两条链会抢同一个游标
                WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<BackfillWorker>().build()
                )
            }
            Result.success(workDataOf("cursor" to batch.cursor, "total" to batch.total))
        } catch (e: CancellationException) {
            throw e // 游标已在 runBatch 的 finally 里落盘，取消后下批从断点继续
        } catch (e: Exception) {
            android.util.Log.e("BackfillWorker", "回填批次异常，稍后重试", e)
            Result.retry()
        }
    }

    companion object {
        const val KEY_RESET = "reset"

        /** 续批与首批共用同一唯一工单名：REPLACE 才能把整条链换掉，KEEP 才不会叠链抢游标 */
        const val WORK_NAME = "target_backfill"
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
