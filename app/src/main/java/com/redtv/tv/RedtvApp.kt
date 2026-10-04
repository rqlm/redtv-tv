package com.redtv.tv

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.work.Configuration
import androidx.work.WorkManager
import com.redtv.tv.core.spider.CollectWorkerFactory

class RedtvApp : Application(), Configuration.Provider {

    private companion object {
        const val TAG = "RedtvApp"
    }

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        cancelLegacyDailyCollect()
        requestBatteryOptimizationExemption()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(CollectWorkerFactory())
            .build()

    /**
     * 采集改到播放稳定期触发后，撤掉老版本排下的"每日 4:00"周期工单，
     * 否则升级过的设备仍会在凌晨偷偷跑一轮。
     */
    private fun cancelLegacyDailyCollect() {
        WorkManager.getInstance(this).cancelUniqueWork("daily_collect")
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
                    android.util.Log.w(TAG, "电池优化豁免请求失败，定时采集可能被 Doze 延迟", e)
                }
            }
        }
    }
}
