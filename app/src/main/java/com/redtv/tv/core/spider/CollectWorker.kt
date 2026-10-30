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
                // 片库待用户处置：这不是"采失败了"，是"这一轮不许采"。
                // 既不记时间戳（那等于对外宣称刚采过），也不 retry（那会把注定被拒的工单按退避一遍遍重排），
                // 按失败收工——失败是终态，唯一工单的名字当场腾出来，用户处置后下一次播放稳定期自然会再排一张
                result.error == CollectorService.ERR_RECOVERY_BLOCKED -> {
                    android.util.Log.i("CollectWorker", "片库待用户处置，本次工单直接收工")
                    Result.failure()
                }
                // 这一段只是用完预算，不是失败：断点已经落盘，下一段由 continuePausedRound 排上
                // （替换工单 + 固定间隔，间隔不随段数增长）。这里绝不能写时间戳——半轮还没采完，
                // 按成功记就是撒谎；返回 success 也不是"整轮采完了"，只是"这一段到此为止、接力棒已交出"
                result.pausedCursor != null -> {
                    val cursor = result.pausedCursor
                    android.util.Log.i(
                        "CollectWorker",
                        "本段采集用完预算，稍后从 typeId=${cursor.typeId} 第 ${cursor.page} 页接着跑"
                    )
                    CollectScheduler.continuePausedRound(applicationContext)
                    Result.success(result.outputData())
                }
                // 配置性错误（无可用采集源）不是重试能救的：也要落时间戳，否则每次播放稳定 30s 都会重排一张工单去撞
                result.error != null -> {
                    CollectScheduler.onCollectFinished(applicationContext, partial = false)
                    Result.failure()
                }
                // 所有源整源都没跑通：一个字节都没进库，重试才有意义
                result.verdict == CollectVerdict.ALL_FAILED -> {
                    android.util.Log.w("CollectWorker", "所有采集源都没跑通，稍后重试")
                    Result.retry()
                }
                // 部分失败：已入库的部分是真的，所以仍报成功；但补采闸门按"没采干净"落，缺的那截半小时后再追
                result.verdict == CollectVerdict.PARTIAL -> {
                    android.util.Log.w("CollectWorker", "本轮采集只成了一半，不写完整成功的时间戳")
                    CollectScheduler.onCollectFinished(applicationContext, partial = true)
                    Result.success(result.outputData())
                }
                else -> {
                    CollectScheduler.onCollectFinished(applicationContext, partial = false)
                    Result.success(result.outputData())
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
 * 采集结果 → WorkData。verdict 也带上：输出里只留计数的话，
 * "部分失败"和"完全成功"在数据层又是同一个形状，判定就白做了。
 */
private fun CollectResult.outputData() = workDataOf(
    "scanned" to scanned,
    "newVideos" to newVideos,
    "duplicates" to duplicates,
    "newLines" to newLines,
    "rejected" to rejected,
    "blocked" to blocked,
    "overQuota" to overQuota,
    "verdict" to verdict.name
)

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
            Mod1BackfillWorker::class.java.name -> Mod1BackfillWorker(appContext, parameters)
            else -> null
        }
    }
}

/**
 * 存量补判 Worker：一次跑完整个游标（872 条约 30–90 秒），写闸忙就 retry。
 * 进度与完成标记都在 prefs 里，工单被杀最多重跑当前一批。
 */
class Mod1BackfillWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        val batch = Mod1BackfillService(applicationContext).run()
        if (batch.deferred) {
            Result.retry()
        } else {
            Result.success(
                workDataOf(
                    "judged" to batch.judged,
                    "fit" to batch.fit,
                    "doubt" to batch.doubt,
                    "reject" to batch.reject,
                    "total" to batch.total
                )
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.e("Mod1Backfill", "补判批次异常，稍后重试", e)
        Result.retry()
    }

    companion object {
        const val WORK_NAME = "mod1_backfill"
    }
}
