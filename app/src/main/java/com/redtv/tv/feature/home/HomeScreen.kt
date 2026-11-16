package com.redtv.tv.feature.home

import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.di.rememberAppContainer
import com.redtv.tv.core.util.PerfLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 「回到顶部」的出现判据改为 item 下标（Lazy 后拿不到"滚了多少像素"的等价物，用户已批准这处观感偏差）：
 *  轮播那一格完全滚出视口才出现。本常数是**联网态**下轮播所在的格号（0=标题、1=轮播）；
 *  断网时第 0 格被提示条占走，轮播右移一格，阈值由调用处同步右移。
 *  设备轮要对帧比旧版，偏早就调大这个常数——调常数，不改判据结构 */
private const val BACK_TO_TOP_AFTER_ITEMS = 1

/** 提示条自动消失时长：不该要求老人按遥控器去关掉一条横幅 */
private const val NOTICE_AUTO_DISMISS_MS = 10_000L

/** 冷启动抢焦最多重试几次、每次隔多久：慢设备上首帧组合比数据到达晚，一次不中就再来。
 *  落地即 break、用户自己动了遥控器也 break，所以这个上限只有在真出问题时才会跑满 */
private const val COLD_START_FOCUS_ATTEMPTS = 30
private const val FOCUS_RETRY_MS = 500L

/**
 * 窗口焦点还没给到本应用时的等待上限。老盒子（Android 9）首装后首启，主线程被 profile 安装压住、
 * 窗口焦点比首帧晚到几十秒；这段时间里 Compose 的 requestFocus 不会落地，不能算进重试预算，
 * 否则预算会在焦点其实可用之前就先耗尽（v0.4.63 在雷电上实测就是这样悬空的）。
 */
private const val COLD_START_FOCUS_WAIT_MS = 60_000L

/** 发出焦点请求后给焦点事件留的派发时间，之后才判定是否真的落地 */
private const val FOCUS_LAND_CHECK_MS = 120L

/** 重试到第几次之后，一旦焦点出现在别的卡片上就认定是用户动了遥控器、从此不再抢 */
private const val FOCUS_GIVE_UP_AFTER_USER_FOCUS = 12

/** 返回首页恢复焦点最多试几轮：先滚到那一行、再要 view 层焦点、再请求、再看焦点事件。项3 改动画滚动后
 *  一轮≈920ms（300 滚动 + 120 落地判定 + 500 重试间隔）、跑满≈9.2s。落地即 break、用户自己动了遥控器也 break，跑满只在真出问题时 */
private const val RESTORE_ATTEMPTS = 10

/** 横向栏按【下】要落地点最多试几轮：第一轮直达（目标就在视口里时不该推动页面），
 *  没挂上或没落地再滚到保证被组合的那一格试第二轮。按键在接管那一刻就已消费掉，
 *  两轮都没落地只能停在原地（异步过程无法把键退回默认分发），只留一条 railDown 未落地日志；
 *  此时目标栏已被滚进视口，用户再按一次【下】第一轮就能直达 */
private const val RAIL_DOWN_ATTEMPTS = 2
private const val TAG_FOCUS = "HomeFocus"

/**
 * 首页主组合。
 *
 * 只做四件事：订阅五路状态、持有焦点/滚动状态、用 effect 驱动 [HomeFocusRestorer]、把数据与事件
 * 交给各视觉分区（[HomeContent] / [HomeEmptyState] / [HomeNotice]）。渲染细节见 HomeSections.kt。
 *
 * 「全部影视」的卡面按窗口取。`collectAsLazyPagingItems` 必须留在外层、不能塞进内容态分支：
 * 里面是 remember(this)，条件调用会让它在加载态/错误态与正常态之间来回重建。
 * 网格行只用 `catalogItems[全局下标]`（get，不是 peek）——只有 get 会向 Paging 登记"我要这一格"，
 * 从而触发按锚点追加页；用 peek 读的话滚过首屏全是空位（R1）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onVideoClick: (Long) -> Unit,
    onResumeWatch: (videoId: Long, episodeIndex: Int, positionSec: Int) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.factory(rememberAppContainer()))
) {
    val loadingState by viewModel.loadingState.collectAsStateWithLifecycle()
    val isOnline by viewModel.onlineState.collectAsStateWithLifecycle()
    val contentState by viewModel.contentState.collectAsStateWithLifecycle()
    val continueWatchState by viewModel.continueWatchState.collectAsStateWithLifecycle()
    val noticeState by viewModel.noticeState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val catalogItems = viewModel.catalogPager.collectAsLazyPagingItems()

    // 回前台静默拉取最新片库（继续观看由 ViewModel 常驻 Flow 实时刷新）；冷启动首帧由 loadHome 负责，跳过一次
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (viewModel.skipNextQuietRefresh) viewModel.skipNextQuietRefresh = false
                else viewModel.quietRefresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val resumeFocusRequester = remember { FocusRequester() }
    val backToTopFocusRequester = remember { FocusRequester() }
    val rowEscapeRequesters = remember { HashMap<Int, FocusRequester>() }
    // 两条横向行【下】的落点卡：最新入库首张、全部影视首行首张。不能用 focusMod 上那个共享的
    // restoreFocusRequester：它只在"lastFocusedKey == 这张卡 且 resumeFocusDone"时才挂上去，落点卡未必满足条件
    val latestFirstFocusRequester = remember { FocusRequester() }
    val gridFirstFocusRequester = remember { FocusRequester() }
    // 回顶那一下要把焦点交给续播行「当前完整可见」那一张（#361），逐张备好；继续观看最多 20 条（HIST-3），这张表有上限
    val resumeCardRequesters = remember { HashMap<Int, FocusRequester>() }
    // 一格步长（卡宽 + 卡间距，px）由续播行量完报上来；没量到之前回顶照旧交第一张（等价改造前行为）
    var resumeCardStride by remember { mutableIntStateOf(0) }
    // 冷启动资格在首页每次进入组合的那一刻定死；用 remember 而非 rememberSaveable——返回首页时必须重新求值
    val coldStartCandidate = remember { viewModel.lastFocusedKey == null }
    val composeView = LocalView.current
    // 窗口焦点是否在本应用手上：老盒子首装后首启时它可能比首帧晚几十秒才给过来，期间 requestFocus 不会落地
    var windowFocused by remember { mutableStateOf(composeView.hasWindowFocus()) }
    DisposableEffect(composeView) {
        val observer = composeView.viewTreeObserver
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { windowFocused = it }
        if (observer.isAlive) observer.addOnWindowFocusChangeListener(listener)
        onDispose { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
    }

    // 滚动位置跨导航保留：用 Saver 让 LazyListState 以"离开时的第一个可见项+偏移"作为**构造初值**
    // （不是启动后再滚一次，否则回首页会先跳顶再闪回）；foundation 1.6.1 还没有 rememberLazyListState
    val homeListState = rememberSaveable(saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0)
    }
    val homeScope = rememberCoroutineScope()
    // ---- 横向滚动位：滚出视口的 item 会被卸载，组件内 remember 随之复位，所以留在本层 ----
    // 轮播位随轮播职责下沉到 HomeBannerSection；继续观看行的滚动位因回顶按钮也读它、留在本层
    val resumeHScroll = rememberSaveable("resumeHScroll", saver = HorizontalScrollSaver) { ScrollState(0) }
    // 焦点事件计数器：lastFocusedKey 只记"是哪张卡"、失焦不清，单看它分不清"焦点真落上了"和"什么都没发生"。
    // 补一个只增的计数当正面信号——只在 onFocusEvent 报 hasFocus 时前进，点别的按钮不会前进，不会造出假成功
    val focusEventTick = remember { mutableIntStateOf(0) }
    val restoreFocusRequester = remember { FocusRequester() }

    val focus = remember(viewModel) {
        HomeFocusRestorer(
            viewModel = viewModel, composeView = composeView, listState = homeListState, scope = homeScope,
            coldStartCandidate = coldStartCandidate, resumeFocusRequester = resumeFocusRequester,
            restoreFocusRequester = restoreFocusRequester, latestFirstFocusRequester = latestFirstFocusRequester,
            gridFirstFocusRequester = gridFirstFocusRequester, rowEscapeRequesters = rowEscapeRequesters,
            resumeCardRequesters = resumeCardRequesters, focusEventTick = focusEventTick,
            resumeScroll = { resumeHScroll.value }, resumeStride = { resumeCardStride },
        )
    }

    // 仅冷启动焦点落在"继续观看"最近一条：老人开机按确定即可续播；返回首页不抢焦点
    LaunchedEffect(continueWatchState.size, windowFocused) {
        focus.coldStartFocus(hasContinueWatch = continueWatchState.isNotEmpty())
    }

    // 焦点落不上来的那一段：把【确定】直接接成"续播最近一部"。挂在这里而不是卡片上的 clickable，是因为
    // 触摸模式下卡片收不到任何按键，只有 Activity 的按键入口还一定工作
    val resumeFirst = continueWatchState.firstOrNull()
    DisposableEffect(viewModel.coldStartHighlight, resumeFirst?.videoId) {
        val first = resumeFirst
        ColdStartResume.action =
            if (viewModel.coldStartHighlight && first != null) {
                { onResumeWatch(first.videoId, first.episodeIndex, first.positionSec) }
            } else {
                null
            }
        onDispose { ColdStartResume.action = null }
    }

    // 返回首页（从详情/播放页 pop 回来重新组合）时，把焦点恢复到离开前最后聚焦的卡片。
    // 判据、重试轮次与收工日志全在 HomeFocusRestorer 里，这里只起一次
    LaunchedEffect(Unit) { focus.restoreFocus() }

    // 提示条到点自己消失（下架提示由详情页/播放器退回时点亮，断网提示不走这条——它由网络状态决定去留）
    LaunchedEffect(noticeState.notice) {
        if (noticeState.notice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 一键回顶：轮播那一格完全滚出视口才出现（贴顶时按它没有意义，还白占一个焦点位）。
        // 断网提示条占掉第 0 格、轮播右移到第 2 格，阈值必须跟着移，否则断网态刚动就冒按钮
        val bannerItemSlot = if (isOnline) BACK_TO_TOP_AFTER_ITEMS else BACK_TO_TOP_AFTER_ITEMS + 1
        val showBackToTop by remember(bannerItemSlot) {
            derivedStateOf { homeListState.firstVisibleItemIndex > bannerItemSlot }
        }
        if (loadingState.isInitializing || loadingState.isLoading || loadingState.errorMessage != null) {
            HomeEmptyState(loadingState = loadingState, isOnline = isOnline, onRetry = viewModel::retryLoad)
        } else {
            HomeContent(
                scope = HomeContentScope(
                    isOnline = isOnline,
                    contentState = contentState,
                    continueWatchState = continueWatchState,
                    cardAt = { rowIndex, column, id ->
                        catalogItems[HomeGrid.cardIndex(rowIndex, column)] ?: VideoBriefDto.placeholder(id)
                    },
                    listState = homeListState,
                    showBackToTop = showBackToTop,
                    onVideoClick = onVideoClick,
                    onResumeWatch = onResumeWatch,
                    onOpenSettings = onOpenSettings,
                    focusMod = focus.focusMod,
                    railDownMod = focus.railDownModifier,
                    resumeFocusRequester = resumeFocusRequester,
                    resumeCardRequesters = resumeCardRequesters,
                    onCardStride = { resumeCardStride = it },
                    firstCardForceHighlight = viewModel.coldStartHighlight,
                    resumeHScroll = resumeHScroll,
                    latestFirstFocusRequester = latestFirstFocusRequester,
                    gridFirstFocusRequester = gridFirstFocusRequester,
                    backToTopFocusRequester = backToTopFocusRequester,
                    rowEscapeRequesters = rowEscapeRequesters,
                )
            )
        }

        // 提示条浮在首页顶部而不是随列表滚走：退回首页时焦点会恢复到上次那张卡片并把页面滚下去，
        // 跟着滚走的提示条等于没提示，用户只会以为 App 莫名其妙回了首页
        HomeNotice(noticeState, Modifier.align(Alignment.TopCenter))

        // 右下角悬浮，避开顶部提示条；回顶后焦点交回续播第一张卡，别让它落在即将消失的按钮上
        // 悬浮件不在几何搜索候选里，进出都只能自己接：入口由每行最后一张卡的 right 边挂，出口见 backToTopKeyModifier
        if (showBackToTop) {
            BackToTopButton(
                onClick = { homeScope.launch { focus.backToTop() } },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 32.dp, bottom = 40.dp)
                    .focusRequester(backToTopFocusRequester)
                    .then(focus.backToTopKeyModifier)
            )
        }
    }
}

/** 悬浮回顶按钮：文字即功能，电视上没有比"回到顶部"更好懂的图标 */
@Composable
private fun BackToTopButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val topScale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1.0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "backToTopScale"
    )
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(topScale)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primary,
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.secondary) else null
    ) {
        Text(
            text = "回到顶部",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )
    }
}

/**
 * 首页焦点引擎：冷启动抢焦、返回首页恢复、横向栏【下】落点、回顶后的焦点交接。
 *
 * 全部从主组合里原样搬出，判据仍在 [HomeGrid] / [HomeRailFocus] / [HomeFocusRestore] /
 * [HomeRowCenter] / [HomeBackToTopFocus] 这些可离线回放的纯逻辑里。`focusMod` / `railDownModifier`
 * 是构造时生成一次的 lambda（等价于原先的 remember(viewModel)）：每次重组新建会让下游卡片入参
 * 永不相等，整棵首页树（含网格上百张卡）随任意一次 state 变化全量重组。
 *
 * 本类刻意留在 HomeScreen.kt 内：ReleaseLogHygieneGuardTest 钉住本文件里 TAG_FOCUS 的
 * PerfLog 读数不少于 14 处（设备轮的落地数靠它们判读），逐点搬家会让该守卫变红。
 */
internal class HomeFocusRestorer(
    private val viewModel: HomeViewModel,
    private val composeView: View,
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val coldStartCandidate: Boolean,
    private val resumeFocusRequester: FocusRequester,
    private val restoreFocusRequester: FocusRequester,
    private val latestFirstFocusRequester: FocusRequester,
    private val gridFirstFocusRequester: FocusRequester,
    private val rowEscapeRequesters: MutableMap<Int, FocusRequester>,
    private val resumeCardRequesters: MutableMap<Int, FocusRequester>,
    private val focusEventTick: MutableIntState,
    private val resumeScroll: () -> Int,
    private val resumeStride: () -> Int,
) {

    // 每张可聚焦卡挂此 modifier：记录焦点位置；组合时若命中"上次焦点键"则挂恢复请求。
    // lambda 内部是调用时现读 VM，语义与改造前逐字一致
    val focusMod: (String) -> Modifier = { key ->
        Modifier
            .onFocusEvent {
                if (it.hasFocus) {
                    viewModel.lastFocusedKey = key
                    focusEventTick.intValue += 1
                    scope.launch { centerFocusedRow(key) }
                    // 焦点真的活过来了（老人自己按遥控器也能走到卡片上）：兜底描边和【确定】接管即刻交棒，
                    // 免得两套机制并存出两圈框，也让正常路径的界面回到原样
                    if (viewModel.coldStartHighlight) {
                        viewModel.coldStartHighlight = false
                        ColdStartResume.action = null
                    }
                }
            }
            .then(
                if (
                    viewModel.lastFocusedKey == key &&
                    HomeFocusRestore.shouldRestoreFocus(coldStartCandidate, viewModel.resumeFocusDone)
                ) {
                    Modifier.focusRequester(restoreFocusRequester)
                } else {
                    Modifier
                }
            )
    }

    // 两条横向行的【下】由这里接管（取证 2026-10-18-q3-q4-focus：栏内卡片高度不等、下一节又尚未
    // 被 LazyColumn 组合时，几何【下】会退到同一行里底边最低的那张，用户因此走不出这一栏）。
    // 算不出落点（下一栏是空的、或焦点根本不在栏里）就返回 false 交回默认分发，绝不吞键。
    val railDownModifier: Modifier = Modifier.onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionDown || event.type != KeyEventType.KeyDown)
            return@onPreviewKeyEvent false
        val snapshot = viewModel.uiState.value
        val landing = HomeRailFocus.landing(
            key = viewModel.lastFocusedKey,
            latest = snapshot.latest,
            catalogIds = snapshot.catalogIds,
            hasOfflineNotice = !snapshot.isOnline,
            hasContinueWatch = snapshot.continueWatch.isNotEmpty()
        ) ?: return@onPreviewKeyEvent false
        scope.launch { landOnRail(landing) }
        true
    }

    // 【左】离开回顶按钮，落回进按钮那一行的最右一张卡。
    // 悬浮件不在几何搜索的候选里，所以这条出口只能自己接管按键；
    // 算不出行号（焦点键是页头项/已失效）或那一行没备好 requester 时返回 false 交回默认分发，
    // 绝不吞键——吞了用户会觉得遥控器坏了
    val backToTopKeyModifier: Modifier = Modifier.onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionLeft || event.type != KeyEventType.KeyDown)
            return@onPreviewKeyEvent false
        val snapshot = viewModel.uiState.value
        val rowIndex = HomeGrid.focusKeyToRowIndex(
            viewModel.lastFocusedKey,
            snapshot.catalogIds
        )
        val escape = rowIndex?.let { rowEscapeRequesters[it] }
        if (escape == null) return@onPreviewKeyEvent false
        scope.launch {
            if (runCatching { escape.requestFocus() }.isSuccess) {
                PerfLog.d(TAG_FOCUS, "backToTop→grid row=$rowIndex 直达")
                return@launch
            }
            // 那一行已被 Lazy 回收，requester 没挂载（requestFocus 抛 IllegalStateException）：
            // 先把该行滚进视口让它重新挂载，再要一次
            val headerCount = HomeGrid.headerItemCount(HomeGrid.headerFlags(snapshot))
            listState.animateScrollToItem(HomeGrid.rowItemIndex(headerCount, rowIndex))
            delay(FOCUS_LAND_CHECK_MS)
            val second = runCatching { escape.requestFocus() }
            PerfLog.d(
                TAG_FOCUS,
                "backToTop→grid row=$rowIndex 滚后${if (second.isSuccess) "命中" else "仍失败"}"
            )
        }
        true
    }

    /**
     * 冷启动抢焦：焦点落在"继续观看"最近一条，老人开机按确定即可续播。
     *
     * 高亮先亮起来，抢焦循环在后台跑：触摸模式下这棵焦点树可以整棵不响应（实测 30 次全部
     * req=ok 却零个节点报到 hasFocus），循环要跑满 ≈19 秒才认输。老人一进首页要看的就这一圈框，
     * 不该为它等 19 秒；焦点真落上来时 onFocusEvent 会把它交棒给真焦点。
     */
    suspend fun coldStartFocus(hasContinueWatch: Boolean) {
        if (coldStartCandidate && !viewModel.resumeFocusDone && hasContinueWatch) {
            viewModel.coldStartHighlight = true
            // 进度数据可能早于首页内容组合到达（还在loading转圈），卡片没上树时 requestFocus 会抛异常，重试直到成功。
            // 成功与否只认"焦点事件真的落到了那张卡上"：requestFocus 不抛异常不代表焦点落地（见 composeView）
            var landed = false
            var attempts = 0
            var waits = 0L
            var stoppedBy = "重试次数用尽"
            while (attempts < COLD_START_FOCUS_ATTEMPTS) {
                if (!composeView.hasWindowFocus()) {
                    // 窗口焦点不在本应用：此刻的请求只会被挂起、不落地，所以只等不计数，等满上限才认输
                    if (waits * FOCUS_RETRY_MS >= COLD_START_FOCUS_WAIT_MS) {
                        stoppedBy = "等窗口焦点超时 ${waits * FOCUS_RETRY_MS}ms"
                        break
                    }
                    waits += 1
                    delay(FOCUS_RETRY_MS)
                    continue
                }
                if (viewModel.resumeFocusDone) {
                    stoppedBy = "已由别的路径完成"
                    break
                }
                val targetKey = viewModel.uiState.value.continueWatch.firstOrNull()
                    ?.let { HomeRailFocus.RESUME_PREFIX + it.videoId }
                if (targetKey == null) {
                    stoppedBy = "继续观看变空"
                    break
                }
                attempts += 1
                // 先确保 view 层焦点在组合宿主上，否则 Compose 的焦点树还没激活，请求不会落地
                if (!composeView.isFocused) composeView.requestFocus()
                val req = runCatching { resumeFocusRequester.requestFocus() }
                delay(FOCUS_LAND_CHECK_MS)
                val last = viewModel.lastFocusedKey
                if (last == targetKey) {
                    landed = true
                    viewModel.resumeFocusDone = true
                    break
                }
                if (last != null && attempts > FOCUS_GIVE_UP_AFTER_USER_FOCUS) {
                    // 焦点已经落在别的卡上＝用户自己动了遥控器，继续抢会把他的焦点顶掉
                    stoppedBy = "焦点已被 $last 拿走"
                    break
                }
                PerfLog.d(
                    TAG_FOCUS,
                    "attempt#$attempts touch=${composeView.isInTouchMode}" +
                        " viewFocused=${composeView.isFocused}" +
                        " winFocused=${composeView.hasWindowFocus()}" +
                        " shown=${composeView.isShown} req=${if (req.isSuccess) "ok" else req.exceptionOrNull()?.javaClass?.simpleName}" +
                        " target=$targetKey"
                )
                delay(FOCUS_RETRY_MS)
            }
            PerfLog.d(
                TAG_FOCUS,
                "冷启动聚焦续播卡 ${if (landed) "成功（第 $attempts 次，等窗口焦点 ${waits * FOCUS_RETRY_MS}ms）" else "未落地（$attempts 次；$stoppedBy），改走【确定】兜底"}"
            )
            // 抢焦失败＝这棵 Compose 焦点树这一轮整棵不响应：view 层焦点已在组合宿主上、FocusOwner 也已
            // enter，30 次请求全部 req=ok 却没有任何节点报到 hasFocus。判据是触摸模式：touch=true 时全败，
            // 而触摸模式是**整块屏幕的系统态**，一次 MotionEvent 就会把它打开并一直留到下一次按键——
            // 所以老盒子开机首启（雷电实测）会中，测试机上被 `input tap` 碰过之后也会中（v0.4.67 在
            // emulator-5554 实测：20 次 dump 全部 focused=0，注一次 DPAD 立刻 focused=1）。
            // 高亮与【确定】接管都不依赖这个循环的胜负：前者在第一帧就画，后者跟着高亮一起挂上
        } else if (!coldStartCandidate) {
            // 从详情页/播放器回到首页：这次不抢焦，也不把冷启动那圈假框留在续播卡上——
            // 焦点此时在用户走过的那张卡上，两圈框同时亮着等于没告诉他按确定会发生什么
            viewModel.coldStartHighlight = false
        }
    }

    /**
     * 返回首页恢复焦点。每轮现算行号、先滚后聚焦，成功判据只认"那张卡真的报来焦点事件"。
     * 各逃逸分支的判据在 [HomeFocusRestore.decide]，这里只负责观测与执行。
     */
    suspend fun restoreFocus() {
        val key = viewModel.lastFocusedKey
        if (!HomeFocusRestore.shouldRestoreFocus(coldStartCandidate, viewModel.resumeFocusDone) || key == null) {
            return
        }
        var attempts = 0
        var landed = false
        var reqFailStreak = 0
        var lastReq: Result<Unit>? = null
        // 基线只取一次，取在开工之前：evented 的含义是「本次恢复以来有没有报过 hasFocus」。
        // 若像每轮现取那样把基线随轮前移，一轮 620ms 里只有 120ms 算观察窗——用户自己动遥控器的事件
        // 落在 500ms 间隙里就被下一轮吸收掉，让位分支在八成时间里等于没有；老设备上恢复请求的焦点事件
        // 迟到于 120ms 窗更是常态，那样会跑满 10 轮打 landed=false，而焦点其实早就落上了（污染落地数）
        val tickAtEntry = focusEventTick.intValue
        while (attempts < RESTORE_ATTEMPTS) {
            attempts += 1
            // 每轮从 VM 现算页头项数与目标行：继续观看栏会在往返途中出现/消失、静默刷新会换掉目录，
            // 槽位随之平移，用进门时快照的 headerCount 会滚错行
            val snapshot = viewModel.uiState.value
            val headerCount = HomeGrid.headerItemCount(HomeGrid.headerFlags(snapshot))
            // 行号只从全量 catalogIds 算，与"那一页加载了没有"无关：卡面还没取到不等于这张卡不在了
            // （那是 CardGone 的语义，会误判成"卡片被清退，不必恢复焦点"）
            val target = HomeGrid.focusKeyToRowItem(key, snapshot.catalogIds, headerCount)
            // 双载体之二：常规往返时上面那个视口保位已把目标行组合出来，摘掉这条也不显形（T9-M1 实证绿）；
            // 目标行真被回收时 requestFocus 会抛 IllegalStateException，全靠这条救回（T9-M2 两条同时摘才见红）。
            // 所以单看常规路径它像死代码，实际不是——清死代码前先跑 T9 那套负向对照
            if (target != null) listState.animateScrollToItem(target)
            if (!composeView.isFocused) composeView.requestFocus()
            val req = runCatching { restoreFocusRequester.requestFocus() }
            lastReq = req
            if (req.isFailure) reqFailStreak += 1 else reqFailStreak = 0
            delay(FOCUS_LAND_CHECK_MS)
            val last = viewModel.lastFocusedKey
            val evented = focusEventTick.intValue != tickAtEntry
            when (
                HomeFocusRestore.decide(
                    evented = evented,
                    last = last,
                    key = key,
                    target = target,
                    reqFailed = req.isFailure,
                    reqFailStreak = reqFailStreak
                )
            ) {
                RestoreOutcome.Landed -> {
                    // 成功只认正面事件：这一轮真有节点报了 hasFocus，且报的就是离开前那张卡
                    landed = true
                    break
                }
                RestoreOutcome.Yielded -> {
                    // 焦点落到了别的卡＝用户自己动了遥控器，再抢就把他的焦点顶掉了
                    PerfLog.d(TAG_FOCUS, "restore#$attempts 让位于 $last")
                    break
                }
                RestoreOutcome.KeyCleared -> {
                    // 回顶按钮把键清了：目标卡已不再是"上次聚焦的那张"，继续滚只是跟用户抢视口
                    PerfLog.d(TAG_FOCUS, "restore#$attempts 键已清空，停止")
                    break
                }
                RestoreOutcome.CardGone -> {
                    // DEF-Q2A(r4)：行号都算不出来＝那张卡不在页上，再滚十轮也等不到它
                    PerfLog.d(TAG_FOCUS, "restore#$attempts 目标卡不在页上，停止 key=$key")
                    break
                }
                RestoreOutcome.NeverComposed -> {
                    // DEF-Q2A(r5)：滚到了那一行却连续两轮要不到焦点＝这一帧它组合不出来
                    PerfLog.d(TAG_FOCUS, "restore#$attempts 连续$reqFailStreak 轮组合不出来，停止 target=$target")
                    break
                }
                RestoreOutcome.Retry -> Unit
            }
            PerfLog.d(
                TAG_FOCUS,
                "restore#$attempts viewFocused=${composeView.isFocused}" +
                    " winFocused=${composeView.hasWindowFocus()}" +
                    " touch=${composeView.isInTouchMode}" +
                    " req=${if (req.isSuccess) "ok" else req.exceptionOrNull()?.javaClass?.simpleName}" +
                    " evented=$evented target=$target key=$key"
            )
            delay(FOCUS_RETRY_MS)
        }
        // 收工必留一行：成功与失败在 logcat 里不能长同一个样（设备轮要靠这条判落地）
        PerfLog.d(
            TAG_FOCUS,
            "restore 结束 landed=$landed attempts=$attempts key=$key" +
                " req=${lastReq?.let { if (it.isSuccess) "ok" else it.exceptionOrNull()?.javaClass?.simpleName }}"
        )
    }

    /**
     * 一键回顶：清掉焦点键、滚到顶，再把焦点交给继续观看行「当前完整可见」那张卡（#361）。
     *
     * 拿不到该下标的 requester 时不抢焦、只记一条 warn——与冷启动那条 resumeFocusRequester
     * 分支刻意不同：冷启动是首帧卡片还没组合、用户正等着「按确定续播」，值得每 500ms 重试；
     * 这里返回 null 只可能是该下标从未登记/尚未组合（map 只 getOrPut，Lazy 回收只会让
     * requester 脱离、containsKey 仍为 true），重试只会再把用户正看的视口拖一次；
     * 而回落到第 0 张会重演 #361（行被拖回首张）。
     */
    suspend fun backToTop() {
        viewModel.lastFocusedKey = null
        listState.animateScrollToItem(0, 0)
        val count = viewModel.uiState.value.continueWatch.size
        val index = HomeBackToTopFocus.visibleIndex(resumeScroll(), resumeStride(), count)
        val requesterIndex = HomeBackToTopFocus.requestableIndex(
            index = index,
            hasPerCardRequester = resumeCardRequesters.containsKey(index)
        )
        if (requesterIndex == null) {
            Log.w(TAG_FOCUS, "回顶聚焦 目标卡未组合 idx=$index count=$count")
            return
        }
        val requester = if (requesterIndex == 0) resumeFocusRequester
        else resumeCardRequesters.getValue(requesterIndex)
        delay(FOCUS_LAND_CHECK_MS)
        if (!composeView.isFocused) composeView.requestFocus()
        val req = runCatching { requester.requestFocus() }
        PerfLog.d(
            TAG_FOCUS,
            "回顶聚焦 idx=" + index + "/" + count +
                " scroll=" + resumeScroll() + " stride=" + resumeStride() +
                " req=" + (if (req.isSuccess) "ok" else req.exceptionOrNull()?.javaClass?.simpleName)
        )
    }

    /**
     * 焦点落到哪一行就把那一行滚到屏幕竖直中间（用户 2026-10-31 需求③）。
     *
     * 判据全在 [HomeRowCenter] 里离线钉住，这里只做三件运行期的事：现读当期目录算出目标格、
     * 从 layoutInfo 现取那一格的偏移与高度、按差值滚动。
     * 目标格不在视口里时什么都不做：焦点事件只会在已组合的卡上触发，真不在视口里说明这一帧
     * 布局还没跟上（静默刷新把目录换掉了），此时硬滚一次等于跟用户抢视口。
     * 页头（轮播/标题/设置）由 itemKeyFor 返回 null 豁免——需求③原文就把「首页滚动海报墙」排除在外。
     */
    private suspend fun centerFocusedRow(focusKey: String) {
        val itemKey = HomeRowCenter.itemKeyFor(focusKey, viewModel.uiState.value.catalogIds)
            ?: return
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == itemKey } ?: return
        val delta = HomeRowCenter.scrollDelta(item.offset, item.size, info.viewportSize.height) ?: return
        // 一格以内的抖动不值得动页面：同一行内左右走位每次都命中这里
        if (abs(delta) <= 1) return
        listState.scrollBy(delta.toFloat())
    }

    /**
     * 横向栏【下】的落地过程。成功判据与恢复焦点那套一致：只认"目标卡真的报来焦点事件"
     * （focusEventTick 前进 + lastFocusedKey 就是目标），requestFocus 不抛异常不算成功。
     */
    private suspend fun landOnRail(landing: RailLanding) {
        val requester = if (landing.target == RailTarget.Latest)
            latestFirstFocusRequester else gridFirstFocusRequester
        val tickAtEntry = focusEventTick.intValue
        for (attempt in 1..RAIL_DOWN_ATTEMPTS) {
            // 首轮不滚：目标栏已经在视口里时，整页被推一格本身就是异动
            if (attempt > 1) listState.animateScrollToItem(landing.scrollToItem)
            if (!composeView.isFocused) composeView.requestFocus()
            val req = runCatching { requester.requestFocus() }
            delay(FOCUS_LAND_CHECK_MS)
            val evented = focusEventTick.intValue != tickAtEntry
            val landed = evented && viewModel.lastFocusedKey == landing.focusKey
            PerfLog.d(
                TAG_FOCUS,
                "railDown#$attempt 目标=${landing.focusKey} item=${landing.scrollToItem}" +
                    " req=${if (req.isSuccess) "ok" else req.exceptionOrNull()?.javaClass?.simpleName}" +
                    " evented=$evented landed=$landed"
            )
            if (landed) return
            if (evented) {
                // 焦点事件报来了却不是目标卡：继续硬抢会把用户（或系统默认分发）刚放下的焦点顶掉，
                // 与恢复焦点那套同一口径——见好就收，只留日志
                PerfLog.d(TAG_FOCUS, "railDown 让位 焦点=${viewModel.lastFocusedKey} 目标=${landing.focusKey}")
                return
            }
        }
        PerfLog.d(TAG_FOCUS, "railDown 未落地 目标=${landing.focusKey}")
    }
}
