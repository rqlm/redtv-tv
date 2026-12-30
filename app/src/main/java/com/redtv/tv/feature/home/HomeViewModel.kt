package com.redtv.tv.feature.home

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.PagingData
import com.redtv.tv.core.data.LibraryReadiness
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.core.util.NetworkMonitor
import com.redtv.tv.core.util.PerfLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class HomeViewModel(private val repository: LocalRepository, private val noticed: AppNoticer) : ViewModel() {
    // 冷启动自动聚焦"继续观看"只做一次；标记放 ViewModel 层，返回首页/热恢复不重触发，进程死亡自然重置
    var resumeFocusDone = false

    // 冷启动那次 ON_RESUME 由 loadHome 负责，只跳过一次静默刷新。
    // 同样必须是 ViewModel 层：放 composable 的话每次从详情页返回都会把它重置成"待跳过"，
    // 于是真正那次前台恢复（夜间采集刚跑完，最需要刷新）反而被吃掉
    var skipNextQuietRefresh = true

    // 首页内最后一次获得焦点的卡片键，返回首页时恢复到该卡片（随 ViewModel 跨导航存活）
    var lastFocusedKey: String? = null
        set(value) {
            field = value
            if (value != replacementKey) replacementKey = null
        }

    // 只用于目标被移走后的单次请求，落地仍由焦点事件确认。
    internal var replacementKey by mutableStateOf<String?>(null)
        private set

    internal fun finishReplacement(key: String) {
        if (replacementKey == key) replacementKey = null
    }

    // 冷启动那一下，"继续观看"第一格要先按聚焦态画出来，直到焦点真落上来才交棒（抢焦循环见 HomeScreen）。
    // 为什么不等抢焦失败再画：触摸模式下 Compose 焦点树整棵不响应（Android 9 开机首启那一次、以及任何
    // 一次 MotionEvent 之后的系统态），循环要跑满 30 次 ≈19 秒才认输——老人等的就是这一圈框，
    // 让它从第一帧就在，比"迟到 19 秒的真焦点"有用。同时【确定】也接到 Activity 按键入口，
    // 保证"开机→按确定→接着看"这条链在焦点落不上来的机器上必然通
    var coldStartHighlight by mutableStateOf(false)

    // ---- 子状态流：按变化频率与耦合度拆为五条，组合流 uiState 供测试与快照读取兼容 ----
    // 加载/初始化/错误：变化最频繁，与内容数据无耦合
    private val _loadingState = MutableStateFlow(HomeLoadingState(isLoading = true))
    val loadingState: StateFlow<HomeLoadingState> = _loadingState.asStateFlow()

    // 在线状态：断网时翻转，独立一条
    private val _onlineState = MutableStateFlow(true)
    val onlineState: StateFlow<Boolean> = _onlineState.asStateFlow()

    // 内容数据：轮播/最新入库/全部影视目录
    private val _contentState = MutableStateFlow(HomeContentState())
    val contentState: StateFlow<HomeContentState> = _contentState.asStateFlow()

    // 继续观看：常驻 Flow 实时刷新，独立一条避免内容刷新带动
    private val _continueWatchState = MutableStateFlow(emptyList<ProgressItemDto>())
    val continueWatchState: StateFlow<List<ProgressItemDto>> = _continueWatchState.asStateFlow()
    private var unavailableIds: Set<Long> = emptySet()

    /** 重组前旧卡片仍可能收到确定键，触发时再核对当前可用条目。 */
    internal fun canOpen(id: Long): Boolean = with(_contentState.value) {
        id in catalogIds || latest.any { it.id == id } || featured.any { it.id == id }
    }

    internal fun resumeItem(id: Long): ProgressItemDto? =
        _continueWatchState.value.firstOrNull { it.videoId == id }

    private fun publish(content: HomeContentState, progress: List<ProgressItemDto>) {
        val resume = if (unavailableIds.isEmpty()) progress else progress.filterNot { it.videoId in unavailableIds }
        HomeFocusRestore.afterRemoval(
            lastFocusedKey, _contentState.value, content, _continueWatchState.value, resume
        )?.let { target ->
            lastFocusedKey = target
            replacementKey = target
        }
        _contentState.value = content
        _continueWatchState.value = resume
    }

    // 提示条与片库重建横幅
    private val _noticeState = MutableStateFlow(HomeNoticeState())
    val noticeState: StateFlow<HomeNoticeState> = _noticeState.asStateFlow()

    /**
     * 组合流：由五条子流 combine 而成，供测试（vm.uiState.value.xxx）与快照读取（viewModel.uiState.value）兼容。
     * 初始值与原 HomeUiState(isLoading = true) 等价。
     */
    val uiState: StateFlow<HomeUiState> = combine(
        _loadingState, _onlineState, _contentState, _continueWatchState, _noticeState
    ) { loading, online, content, continueWatch, notice ->
        HomeUiState(
            isLoading = loading.isLoading,
            isInitializing = loading.isInitializing,
            isOnline = online,
            featured = content.featured,
            latest = content.latest,
            catalogIds = content.catalogIds,
            continueWatch = continueWatch,
            errorMessage = loading.errorMessage,
            notice = notice.notice,
            libraryRecovery = notice.libraryRecovery
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState(isLoading = true))

    // 片库刷新写回的串行闸：见 refreshCatalog 的 KDoc
    private val catalogRefreshMutex = Mutex()

    /**
     * 首页网格的分页数据流。
     *
     * **必须是 val 属性**：`collectAsLazyPagingItems` 里是 `remember(this)`，以 flow 实例为键——
     * 把它写成每次重组现算的表达式，每次重组都是新实例，Paging 的内存缓存会被打掉，
     * 表现为回前台后滚动位置被拉回第 0 页。
     */
    val catalogPager: Flow<PagingData<VideoBriefDto>> = catalogPagerFlow(
        ids = contentState.map { it.catalogIds },
        scope = viewModelScope,
        cards = repository::catalogCards
    )

    init {
        checkInitialization()
        // 常驻收集观看进度：tb_watch_progress 一变即刷新"继续观看"，无需等页面 resume。
        // 这条流活在整个进程生命周期，抛出去就是首页崩溃，所以只记日志、保留上一次列表（界面不闪空）；
        // 但一次异常不能把列表永久冻住——"看了不进历史记录"就是这么来的，歇一会儿再重订阅
        viewModelScope.launch {
            while (isActive) {
                try {
                    repository.getContinueWatchFlow().collect { list ->
                        publish(_contentState.value, list)
                    }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "继续观看流中断，保留上次列表后重订阅", e)
                    delay(REPORT_RESUBSCRIBE_MS)
                }
            }
        }
        viewModelScope.launch {
            NetworkMonitor.isOnline.collect { online ->
                _onlineState.value = online
            }
        }
        // 下架提示条：详情页/播放器退回时带来的片名在这里落成文案，由 UI 到时 clearNotice
        viewModelScope.launch {
            noticed.videoGoneNotice.collect { title ->
                val text = title?.let { ErrorClassifier.goneNotice(it, "，已为你返回首页") }
                _noticeState.update { it.copy(notice = text) }
            }
        }
        // 片库重建横幅：常驻提示，不进上面那条一次性 notice——notice 会被 clearNotice 吃掉，
        // 而"进度没保住、可以去设置里找回"这件事不能因为老人按了一下遥控器就消失。
        // StateFlow collect 先到当前值（开机时挂横幅），处置完再推 null（当场收掉），不需要额外刷新时机
        viewModelScope.launch {
            noticed.libraryRecoveryNotice.collect { text ->
                _noticeState.update { it.copy(libraryRecovery = text) }
            }
        }
    }

    fun clearNotice() {
        _noticeState.update { it.copy(notice = null) }
        noticed.consumeVideoGoneNotice()
    }

    /** 首启等待片库就绪：迁移链一完成立刻醒；断网时退回 5s 节拍重触发整条初始化链（首启断网失败原本无重试通道） */
    private fun checkInitialization() {
        viewModelScope.launch {
            if (!repository.isInitialized()) {
                _loadingState.update { it.copy(isLoading = false, isInitializing = true, errorMessage = null) }
                var attempt = 0
                var ready = false
                while (attempt < INIT_MAX_ATTEMPTS && !repository.isInitialized()) {
                    attempt++
                    if (!ready) {
                        // 信号只消费一次：迁移链跑完但首采失败时，后续仍按 5s 节拍重试，不会空转
                        ready = withTimeoutOrNull(INIT_POLL_MS) { noticed.libraryReady.first { it } } != null
                    } else {
                        delay(INIT_POLL_MS)
                    }
                    if (NetworkMonitor.currentOnline()) noticed.retryInitialize()
                }
                if (!repository.isInitialized()) {
                    _loadingState.update {
                        it.copy(
                            isInitializing = false,
                            errorMessage = ErrorClassifier.classify(
                                null,
                                NetworkMonitor.currentOnline(),
                                "数据初始化未完成，请检查网络后重试"
                            )
                        )
                    }
                    return@launch
                }
                loadHome()
                return@launch
            }

            // 库非空也一样等迁移链收尾：开机四阶段里的"片库合并/红线清退"在后台删条目，
            // 首页若在它之前渲染，用户点到的卡片可能正好在这一秒被打成墓碑——详情就成了"视频不存在"
            val inTime = awaitLibraryReady()
            val firstRead = launch { refreshCatalog(showLoading = true) }
            if (!inTime) {
                // 这一行是取证钩子：没它，“门禁够不够长”在设备上根本读不出来（P1-1 的坑就是这么来的：
                // 门闩与实测漂了十个版本，日志里一句没说）。必须走 W 级：release 的 -assumenosideeffects
                // 剥的是 v/d/i，只有 w/e 出厂——拿 I 写取证线等于取证钩子自己先被剪掉。
                Log.w(TAG, "首帧门禁超时放行（>${LibraryReadiness.FIRST_LAUNCH_GATE_MS}ms）：迁移链未收尾，本轮画面可能含待下架条目")
                // 超时放行后迁移才跑完：补拉一次，把"用户停在首页不动、不触发静默刷新"的窗口也关掉。
                // 补拉必须封顶（旧代码是无超时的 first）：迁移永不到达时那个协程就永久挂着，
                // 首页于是长期停在"含未清退条目"的那一份库上——比多转两秒严重得多。
                val caughtUp = withTimeoutOrNull(LibraryReadiness.POST_GATE_AWAIT_MS) {
                    noticed.libraryReady.first { it }
                } != null
                if (!caughtUp) {
                    Log.w(TAG, "迁移链在补拉封顶（${LibraryReadiness.POST_GATE_AWAIT_MS}ms）内仍未收尾，本轮不再等待；后续由静默刷新纠正")
                }
                // 迁移也可能在第一次查询期间结束。等首读结果再决定是否需要恢复错误页。
                firstRead.join()
                refreshCatalog(showLoading = _loadingState.value.errorMessage != null)
            }
        }
    }

    /**
     * 迁移链最多等 [LibraryReadiness.FIRST_LAUNCH_GATE_MS]：清退卡死时宁可放行（下架已有兜底），
     * 不能让首页永久转圈。数值不在这里写：以前就地一个 8s，实测数据初始化要 9.81s，
     * 新装首启因此每回都走超时降级；阈值归 [LibraryReadiness] 与实测对账，单测盯着这条关系。
     */
    private suspend fun awaitLibraryReady(): Boolean =
        noticed.libraryReady.value ||
            withTimeoutOrNull(LibraryReadiness.FIRST_LAUNCH_GATE_MS) { noticed.libraryReady.first { it } } != null

    /** 错误页重试：片库仍为空则回到等待初始化流程，否则正常加载 */
    fun retryLoad() {
        viewModelScope.launch {
            if (!repository.isInitialized()) checkInitialization() else loadHome()
        }
    }

    fun loadHome() {
        viewModelScope.launch { refreshCatalog(showLoading = true) }
    }

    /** 回前台静默刷新片库与轮播：夜间定时采集的新内容无需重启即可见（继续观看由常驻 Flow 实时刷新） */
    fun quietRefresh() {
        viewModelScope.launch { refreshCatalog(showLoading = false) }
    }

    /**
     * 首页片库刷新的唯一入口：冷启动、错误页重试、回前台静默刷新都走这里。
     *
     * Mutex 是必需的：静默刷新撞上重试时两次写回会交叠，后完成的那次拿更旧的快照把整屏压回去
     * （用户看到的就是"首页闪回旧片库"）。加载态的翻转留在锁外，保证按下重试立刻有反馈。
     *
     * `showLoading` 同时决定三件事，**这条不对称是既有口径、不是疏漏**：
     *  - `true`（loadHome）：失败写 `errorMessage`、成功写 `continueWatch`、记一条耗时日志；
     *  - `false`（静默刷新、首读成功后的补读）：失败保留现画面，成功仅从实时进度中排除已确认
     *    不可见的条目。查询瞬间的旧快照不能压回刚由常驻 Flow 上报的续播点。
     */
    private suspend fun refreshCatalog(showLoading: Boolean) {
        if (showLoading) {
            _loadingState.update { it.copy(isLoading = true, isInitializing = false, errorMessage = null) }
        }
        catalogRefreshMutex.withLock {
            // 本地数据库无缓存概念，直接查询
            val startedAt = android.os.SystemClock.elapsedRealtime()

            repository.getHomeScreen().onSuccess { data ->
                unavailableIds = data.unavailableIds
                publish(
                    HomeContentState(data.featured, data.latest, data.catalogIds),
                    if (showLoading) data.continueWatch else _continueWatchState.value
                )
                if (showLoading) {
                    _loadingState.update { it.copy(isLoading = false, errorMessage = null) }
                    PerfLog.d("HomePerf", "loadHome = ${android.os.SystemClock.elapsedRealtime() - startedAt} ms")
                }
            }.onFailure { e ->
                if (showLoading) {
                    _loadingState.update { it.copy(isLoading = false, errorMessage = e.message ?: "加载失败") }
                } else {
                    Log.w(TAG, "静默刷新失败，保留当前片库画面", e)
                }
            }
        }
    }

    companion object {
        private const val TAG = "HomeViewModel"
        // 首启等待最多 5 分钟（60 × 5s），与旧版一致
        private const val INIT_MAX_ATTEMPTS = 60
        private const val INIT_POLL_MS = 5_000L
        // 首帧对迁移链的等待封顶已移到 LibraryReadiness.FIRST_LAUNCH_GATE_MS（与实测耗时对账、可单测）
        // 常驻流断了隔多久重订阅：给瞬时故障（库锁、迁移中）留出恢复窗口，又不必贴着 CPU 空转
        private const val REPORT_RESUBSCRIBE_MS = 3_000L

        fun factory(container: AppContainer) = viewModelFactory {
            initializer { HomeViewModel(container.repository, container.noticed) }
        }
    }
}

/**
 * 冷启动抢焦失败时的【确定】接管：首页把"续播最近一部"挂上来，MainActivity 收到确定键直接执行。
 *
 * 只在焦点树整棵不响应的那台老盒子（Android 9）上用得上——那时卡片上的 clickable 收不到任何按键，
 * 而 Activity.dispatchKeyEvent 由 DecorView 在派发给子树之前调用，与焦点在谁身上无关。
 * 焦点正常落地的设备永远不会有值，等于不存在。
 */
object ColdStartResume {
    @Volatile
    var action: (() -> Unit)? = null

    /**
     * 处理一次按键，返回 true 表示按键已被兜底吃掉、不要再往下派发。
     *
     * 长按【确定】时系统会连续送 ACTION_DOWN(repeatCount>0)：这些重复键必须吞掉（否则漏给下层会
     * 触发卡片自己的点击），但不能重复续播，也不能提前摘掉兜底。只有 repeatCount 归零的那次才
     * 真正执行，并且先摘再调——动作内部再读兜底时不会看到已被消费的旧值。
     */
    internal fun consume(actionDown: Boolean, repeatCount: Int, isEnter: Boolean): Boolean {
        val resume = action ?: return false
        if (!actionDown || !isEnter) return false
        if (repeatCount > 0) return true
        action = null
        resume()
        return true
    }
}
