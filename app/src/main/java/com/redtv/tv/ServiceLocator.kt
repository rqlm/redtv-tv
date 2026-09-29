package com.redtv.tv

import android.content.Context
import com.redtv.tv.core.data.CategoryFixMigration
import com.redtv.tv.core.data.DataInitializer
import com.redtv.tv.core.data.LibraryDedupMigration
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.RedLinePurgeMigration
import com.redtv.tv.core.spider.CollectorService
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 手工依赖注入（PoC 单模块，够用） */
object ServiceLocator {

    // 进程级后台 scope：SupervisorJob 保证单个子任务失败不波及其他任务，异常可被各 launch 内部处理
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var repository: LocalRepository
        private set

    private lateinit var appContext: Context

    fun init(context: Context) {
        NetworkMonitor.init(context.applicationContext)
        appContext = context.applicationContext
        repository = LocalRepository(context.applicationContext)

        // 异步初始化数据（首次启动时插入默认 CMS 源并采集）
        appScope.launch {
            DataInitializer.initialize(context.applicationContext)
            // 覆盖升级拿不到新 asset 片库，存量重复只能开机时自己合并
            LibraryDedupMigration.runIfNeeded(context.applicationContext)
            // 合并后先清退非红色条目，再给活下来的校正分类
            RedLinePurgeMigration.runIfNeeded(context.applicationContext)
            // 错归的剧要按戏种/年代挪回正确分类，同样只对重装设备自动生效
            CategoryFixMigration.runIfNeeded(context.applicationContext)
        }
    }

    /** 断网恢复/初始化失败后的重新采集入口；CollectorService 内部互斥，重复触发安全 */
    fun retryCollect() {
        appScope.launch {
            runCatching { CollectorService(appContext).collectAll() }
                .onFailure { android.util.Log.e("ServiceLocator", "重触发采集失败: ${it.message}") }
        }
    }
}
