package com.redtv.tv

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.work.Configuration
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.redtv.tv.core.spider.CollectWorker
import com.redtv.tv.core.spider.CollectWorkerFactory
import com.redtv.tv.core.spider.calculateNextCollectDelay
import java.util.concurrent.TimeUnit

class RedtvApp : Application(), Configuration.Provider {

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        scheduleCollectTasks()
        requestBatteryOptimizationExemption()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(CollectWorkerFactory())
            .build()

    private fun scheduleCollectTasks() {
        val workManager = WorkManager.getInstance(this)

        // 每日采集任务（间隔 24 小时）
        val collectRequest = PeriodicWorkRequest.Builder(
            CollectWorker::class.java,
            24, TimeUnit.HOURS,
            15, TimeUnit.MINUTES // 灵活区间
        )
            .setInitialDelay(calculateNextCollectDelay(), TimeUnit.MILLISECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            "daily_collect",
            androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            collectRequest
        )
    }

    /**
     * 请求电池优化豁免，确保 WorkManager 定时任务不被 Doze 模式延迟
     */
    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val isIgnoring = powerManager.isIgnoringBatteryOptimizations(packageName)

            if (!isIgnoring) {
                try {
                    val intent = Intent().apply {
                        action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                        data = Uri.parse("package:$packageName")
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                } catch (e: Exception) {
                    // 部分厂商可能不支持此 Intent，静默失败
                    e.printStackTrace()
                }
            }
        }
    }
}
