package com.redtv.tv

import android.content.Context
import android.util.Log
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.CatalogMigrations
import com.redtv.tv.core.data.CollectSchedulePort
import com.redtv.tv.core.data.DataInitializer
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.LibraryIntegrity
import com.redtv.tv.core.data.LibraryReadiness
import com.redtv.tv.core.data.LibraryRecovery
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.PlaybackPort
import com.redtv.tv.core.data.SpiderPorts
import com.redtv.tv.core.spider.CollectScheduler
import com.redtv.tv.core.spider.DoubanDoulist
import com.redtv.tv.core.spider.FilterModelSource
import com.redtv.tv.core.spider.PlaybackGate
import com.redtv.tv.core.spider.SpiderCollector
import com.redtv.tv.core.spider.SynopsisGate
import com.redtv.tv.core.util.NetworkMonitor
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.redtv.tv.core.util.PerfLog

/** 手工依赖注入（PoC 单模块，够用） */
object ServiceLocator : AppNoticer {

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

    /** 片库导出/恢复：设置页拿它，启动钩子也用同一个实例 */
    lateinit var backup: LibraryBackup
        private set

    /**
     * 采集侧端口（AR-03）：feature 层经 AppContainer 拿到的就是这两个实例。
     * 实现在 core.spider，编译期依赖只存在于本装配点，播放页不再 import spider。
     */
    val playback: PlaybackPort = PlaybackGate
    val collectSchedule: CollectSchedulePort = CollectScheduler

    // 开机七阶段跑完即置真。首启等待靠它立刻醒，不必等满一个轮询间隔；
    // 只表达"迁移链跑完了"，不表达片库已就绪——首启断网时跑完也是空的
    private val _libraryReady = MutableStateFlow(false)
    override val libraryReady: StateFlow<Boolean> = _libraryReady.asStateFlow()

    // 下架条目提示（片名，可为空）：详情页/播放器发现条目已被清退时写入，首页提示条消费后置空。
    // 放进程级而不是导航参数，是因为"退回首页"这条路不带自定义参数；null 表示"没有待显示的提示"
    private val _videoGoneNotice = MutableStateFlow<String?>(null)
    override val videoGoneNotice: StateFlow<String?> = _videoGoneNotice.asStateFlow()

    /** 空串是"查不到片名也要给个说法"的合法提示，不能和 null（无提示）混为一谈 */
    override fun notifyVideoGone(title: String?) {
        _videoGoneNotice.value = title ?: ""
    }

    override fun consumeVideoGoneNotice() {
        _videoGoneNotice.value = null
    }

    /**
     * 片库损坏重建后欠着的那笔账（横幅文案，null 表示没有）。首页横幅和采集闸门读的都是这一个事实：
     * 分成两处判就会出现"横幅还挂着、后台已经在往里写新片"这种自相矛盾的中间态。
     *
     * 开机时从磁盘读一次就固定在流上：首页每次重组都去开一遍 SharedPreferences 是没必要的磁盘 I/O，
     * 而处置完（[acknowledgeLibraryRecovery]）必须当场让横幅消失，靠流推下去比等页面下次刷新可靠。
     */
    private val _libraryRecoveryNotice = MutableStateFlow<String?>(null)
    override val libraryRecoveryNotice: StateFlow<String?> = _libraryRecoveryNotice.asStateFlow()

    /** 用户认领了这次重建（或成功从备份换回了库）：横幅消失，采集解禁 */
    override fun acknowledgeLibraryRecovery() {
        LibraryRecovery.acknowledge(appContext)
        _libraryRecoveryNotice.value = null
    }

    private lateinit var appContext: Context

    fun init(context: Context) {
        // M6 接口反转的装配点：数据层（LocalRepository/迁移链/DataInitializer）经 SpiderPorts
        // 取采集侧能力，实现留在 core.spider，依赖方向不再倒挂。必须第一件事装好——
        // runAllStages 与各读路径都从这条链上取端口（RedtvApp.onCreate 保证先于一切业务入口）
        SpiderPorts.install(SynopsisGate, DoubanDoulist, FilterModelSource, SpiderCollector)
        NetworkMonitor.init(context.applicationContext)
        appContext = context.applicationContext
        backup = LibraryBackup(appContext)
        // 换库与体检必须早于 Room 第一次开库（库一旦打开，覆盖文件就等于在活的连接上抽掉底），
        // 但不必占着主线程等：先关上门闩，做完再开。所有开库路径在 AppDatabase.getDatabase 里等这道门闩。
        LibraryReadiness.shared.begin()
        repository = LocalRepository(context.applicationContext)
        appScope.launch {
            try {
                backup.applyPendingRestore()
                LibraryIntegrity.checkAndRecover(appContext)
                // 体检刚记下的那笔账读进流：横幅要在"把库弄坏的那一次开机"就挂上
                _libraryRecoveryNotice.value = LibraryRecovery.pendingNotice(appContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 与 LibraryIntegrity 内部一致：体检没跑成也不拦开库，让原有告警去报
                Log.e(TAG, "换库/片库体检异常，按原样继续开库", e)
            } finally {
                LibraryReadiness.shared.finish()
            }
        }

        runAllStages()
    }

    private val stagesRunning = AtomicBoolean(false)

    /**
     * 开机七阶段：顺序有业务含义（先换采集调度规格，再初始化，然后标站点角色、合并去重、清退、校正分类，最后换封面），
     * 但各阶段独立兜底——首启采集失败不该连累迁移；迁移失败自己不写 marker，下次开机自动重试。
     *
     * 重入靠 [stagesRunning] 挡掉：首页每 5s 催一次重试，若每次都排一条链，
     * 五条采集会在同一份库上互相踩（采集内部互斥只会让它们快速返回，但白排一轮队）。
     */
    private fun runAllStages() {
        if (!stagesRunning.compareAndSet(false, true)) {
            Log.i(TAG, "开机阶段仍在进行中，本次触发直接丢弃")
            return
        }
        appScope.launch {
            try {
                // 排在最前：老工单（线性退避那个规格）要在别的阶段可能碰调度器之前就换掉，
                // 带半轮断点的立刻续跑；排在数据初始化之前也保证首启补种的这次排单不会被老工单的 KEEP 吃掉
                runStage("采集调度迁移") { CollectScheduler.migrateBackoffIfNeeded(appContext) }
                runStage("数据初始化") { DataInitializer.initialize(appContext) }
                // 排在初始化之后：补种行已带名册 role，这里把库里全部存量行（含 asset 带来的旧行）统一标定。
                // 清单是唯一来源（顺序即执行顺序），加迁移只改 CatalogMigrations，不用再动这里
                CatalogMigrations.ALL.forEach { entry ->
                    runStage(entry.label) { entry.run(appContext) }
                }
                _libraryReady.value = true
            } finally {
                stagesRunning.set(false)
            }
        }
    }

    private suspend fun runStage(name: String, block: suspend () -> Unit) {
        val startAt = System.currentTimeMillis()
        runCatching { block() }
            .onFailure {
                if (it is CancellationException) throw it
                Log.e(TAG, "$name 失败（耗时 ${System.currentTimeMillis() - startAt}ms）", it)
            }
            .onSuccess { PerfLog.i(TAG, "$name 完成，耗时 ${System.currentTimeMillis() - startAt}ms") }
    }

    /**
     * 初始化失败/中断后的重试入口：整条链重跑一遍。
     * 不只是重采——"源一条都没种上"时单纯采集是空转，
     * 而 [DataInitializer] 会在这个条件下补种默认源再采；各迁移靠自己的 marker 判要不要再动。
     * 链还在跑时本次触发直接丢弃，所以首页 5s 一次的催不会堆成并发的五条采集。
     */
    override fun retryInitialize() = runAllStages()
}
