package com.redtv.tv

import android.content.Context
import android.util.Log
import com.redtv.tv.core.data.CategoryFixMigration
import com.redtv.tv.core.data.CoverFixMigration
import com.redtv.tv.core.data.DataInitializer
import com.redtv.tv.core.data.LibraryDedupMigration
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.RedLinePurgeMigration
import com.redtv.tv.core.spider.CollectorService
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 手工依赖注入（PoC 单模块，够用） */
object ServiceLocator {

    private const val TAG = "ServiceLocator"

    // 进程级后台 scope：SupervisorJob 保证单个子任务失败不波及其他任务；
    // 兜底 handler 是最后一道闸——没有它，任何漏网的异常都会走线程默认处理器把整个 App 打崩
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            Log.e(TAG, "后台任务未捕获异常", e)
        }
    )

    lateinit var repository: LocalRepository
        private set

    // 开机四阶段跑完即置真。首启等待靠它立刻醒，不必等满一个轮询间隔；
    // 只表达"迁移链跑完了"，不表达片库已就绪——首启断网时跑完也是空的
    private val _libraryReady = MutableStateFlow(false)
    val libraryReady: StateFlow<Boolean> = _libraryReady.asStateFlow()

    // 下架条目提示（片名，可为空）：详情页/播放器发现条目已被清退时写入，首页提示条消费后置空。
    // 放进程级而不是导航参数，是因为"退回首页"这条路不带自定义参数；null 表示"没有待显示的提示"
    private val _videoGoneNotice = MutableStateFlow<String?>(null)
    val videoGoneNotice: StateFlow<String?> = _videoGoneNotice.asStateFlow()

    /** 空串是"查不到片名也要给个说法"的合法提示，不能和 null（无提示）混为一谈 */
    fun notifyVideoGone(title: String?) {
        _videoGoneNotice.value = title ?: ""
    }

    fun consumeVideoGoneNotice() {
        _videoGoneNotice.value = null
    }

    private lateinit var appContext: Context

    fun init(context: Context) {
        NetworkMonitor.init(context.applicationContext)
        appContext = context.applicationContext
        repository = LocalRepository(context.applicationContext)

        // 开机五阶段：顺序有业务含义（先合并去重，再清退，然后校正分类，最后换封面），但各阶段独立兜底——
        // 首启采集失败不该连累迁移；迁移失败自己不写 marker，下次开机自动重试
        appScope.launch {
            runStage("数据初始化") { DataInitializer.initialize(appContext) }
            runStage("片库合并") { LibraryDedupMigration.runIfNeeded(appContext) }
            runStage("红线清退") { RedLinePurgeMigration.runIfNeeded(appContext) }
            runStage("分类校正") { CategoryFixMigration.runIfNeeded(appContext) }
            runStage("封面替换") { CoverFixMigration.runIfNeeded(appContext) }
            _libraryReady.value = true
        }
    }

    private suspend fun runStage(name: String, block: suspend () -> Unit) {
        val startAt = System.currentTimeMillis()
        runCatching { block() }
            .onFailure {
                if (it is CancellationException) throw it
                Log.e(TAG, "$name 失败（耗时 ${System.currentTimeMillis() - startAt}ms）", it)
            }
            .onSuccess { Log.i(TAG, "$name 完成，耗时 ${System.currentTimeMillis() - startAt}ms") }
    }

    /** 断网恢复/初始化失败后的重新采集入口；CollectorService 内部互斥，重复触发安全 */
    fun retryCollect() {
        appScope.launch {
            runCatching { CollectorService(appContext).collectAll() }
                .onFailure {
                    if (it is CancellationException) throw it
                    Log.e(TAG, "重触发采集失败: ${it.message}", it)
                }
        }
    }
}
