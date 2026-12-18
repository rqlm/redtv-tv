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
import androidx.compose.ui.res.stringResource
import com.redtv.tv.R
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
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.factory(rememberAppContainer())),
    onOpenSearch: () -> Unit = {}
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
                    onOpenSearch = onOpenSearch,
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
                    .padding(end = 48.dp, bottom = 48.dp)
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
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.secondary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            text = stringResource(R.string.home_back_to_top),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
        )
    }
}
