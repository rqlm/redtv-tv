package com.redtv.tv

import android.content.Context
import com.redtv.tv.core.data.DataInitializer
import com.redtv.tv.core.data.LocalRepository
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

    fun init(context: Context) {
        repository = LocalRepository(context.applicationContext)

        // 异步初始化数据（首次启动时插入默认 CMS 源并采集）
        appScope.launch {
            DataInitializer.initialize(context.applicationContext)
        }
    }
}
