package com.redtv.tv

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.work.Configuration
import androidx.work.WorkManager
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.spider.CollectWorkerFactory
import com.redtv.tv.core.spider.Mod1Scheduler
import com.redtv.tv.core.util.BatteryExemptionPlan
import com.redtv.tv.core.util.CrashRecorder
import com.redtv.tv.core.util.DiagnosticLog
import com.redtv.tv.core.util.ImageLoaderConfig

class RedtvApp : Application(), Configuration.Provider {

    /** feature 层唯一的依赖入口：ServiceLocator 只在这里装配一次，ViewModel 不再直接引用它 */
    lateinit var container: AppContainer
        private set

    /** container 是否已赋值。供 rememberAppContainer 在未装配时给出可读诊断（P1-C）。 */
    val isContainerInitialized: Boolean
        get() = ::container.isInitialized

    private companion object {
        const val TAG = "RedtvApp"
        const val BATTERY_PREFS = "battery"
        const val KEY_BATTERY_ASKED = "asked"
    }

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        container = AppContainer(
            ServiceLocator.repository,
            ServiceLocator.backup,
            ServiceLocator,
            ServiceLocator.playback,
            ServiceLocator.collectSchedule
        )
        // 2026-12-18 诊断增强：日志落盘 + 崩溃现场记录（失败不影响启动）
        runCatching {
            val diagnostics = java.io.File(filesDir, "diagnostics")
            DiagnosticLog.init(diagnostics)
            CrashRecorder.install(diagnostics)
        }.onFailure { Log.w(TAG, "诊断落盘初始化失败（不影响启动）: ${it.message}") }
        ImageLoaderConfig.install(this)
        cancelLegacyDailyCollect()
        runCatching { Mod1Scheduler.scheduleIfNeeded(this) }
            .onFailure { Log.w(TAG, "补判工单排布失败（不影响启动）: ${it.message}") }
        requestBatteryOptimizationExemption()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(CollectWorkerFactory())
            .build()

    /**
     * 采集改到播放稳定期触发后，撤掉老版本排下的"每日 4:00"周期工单，
     * 否则升级过的设备仍会在凌晨偷偷跑一轮。
     *
     * Application.onCreate 里抛异常整个 App 就打不开了，而这是纯清理动作——失败不影响任何功能，
     * 老工单最坏也只是多跑一轮采集，不值得为它把开机赌上。
     */
    private fun cancelLegacyDailyCollect() {
        runCatching {
            WorkManager.getInstance(this).cancelUniqueWork("daily_collect")
        }.onFailure { Log.w(TAG, "撤销旧版每日采集工单失败（不影响使用）: ${it.message}") }
    }

    /**
     * 请求电池优化豁免，确保 WorkManager 定时任务不被 Doze 模式延迟。
     * 只问一次：发起成功后落标记；失败不落，下次冷启动还有一次机会。
     * 同样只图不因"要省电设置"而开不了机：拿不到豁免最多是定时采集被延后。
     */
    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        runCatching {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val granted = powerManager.isIgnoringBatteryOptimizations(packageName)
            val prefs = getSharedPreferences(BATTERY_PREFS, Context.MODE_PRIVATE)
            val asked = prefs.getBoolean(KEY_BATTERY_ASKED, false)
            if (!BatteryExemptionPlan.shouldAsk(Build.VERSION.SDK_INT, granted, asked)) {
                Log.i(TAG, "电池豁免：granted=$granted asked=$asked，本次不请求")
                return
            }
            val intent = Intent().apply {
                action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            prefs.edit().putBoolean(KEY_BATTERY_ASKED, true).apply()
            Log.i(TAG, "电池豁免：已发起一次性请求")
        }.onFailure {
            // 部分厂商 ROM 不支持此 Intent，也可能没有这个设置页
            Log.w(TAG, "电池优化豁免请求失败，定时采集可能被 Doze 延迟", it)
        }
    }
}
