package com.redtv.tv.feature.home

import android.util.Log
import android.view.ViewTreeObserver
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.redtv.tv.R
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.components.ErrorHint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import com.redtv.tv.ui.components.SectionRow
import com.redtv.tv.ui.components.VideoCard
import com.redtv.tv.core.util.PerfLog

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onVideoClick: (Long) -> Unit,
    onResumeWatch: (videoId: Long, episodeIndex: Int, positionSec: Int) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)
) {
    val loadingState by viewModel.loadingState.collectAsStateWithLifecycle()
    val isOnline by viewModel.onlineState.collectAsStateWithLifecycle()
    val contentState by viewModel.contentState.collectAsStateWithLifecycle()
    val continueWatchState by viewModel.continueWatchState.collectAsStateWithLifecycle()
    val noticeState by viewModel.noticeState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    // 「全部影视」的卡面按窗口取。这一句要留在外层、不能塞进 else 分支：
    // collectAsLazyPagingItems 里是 remember(this)，条件调用会让它在加载态/错误态与正常态之间来回重建。
    // 网格行只用 `catalogItems[全局下标]`（get，不是 peek）——只有 get 会向 Paging 登记"我要这一格"，
    // 从而触发按锚点追加页；用 peek 读的话滚过首屏全是空位（R1）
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

    // 仅冷启动焦点落在"继续观看"最近一条：老人开机按确定即可续播；返回首页不抢焦点
    val resumeFocusRequester = remember { FocusRequester() }
    // 悬浮的回顶按钮压在内容之上，几何焦点搜索永远走不到它（候选被内容节点的矩形包住），只能显式接边：
    // 网格每行最后一张按右=进回顶。
    // 它的【左】回边不能也用 focusProperties 写死——落点是"当前焦点在哪一行"这种运行期信息，
    // 一条边只能指向一个固定 requester。改成按行备好 requester（下行），按键时按焦点键现取。
    // 设置入口原先也靠这套显式边接进轮播；它改成随页滚动（跟在标题那一格）后不再需要——
    // 同一布局流里几何搜索天然可达，留着那条边反而会解析到未挂载的 requester 而崩（BUG-3 那一类）
    val backToTopFocusRequester = remember { FocusRequester() }
    /** 网格每一行最后一张卡的焦点请求器，供回顶按钮的【左】出口现取（键 = 行下标，不含页头） */
    val rowEscapeRequesters = remember { HashMap<Int, FocusRequester>() }
    // 两条横向行【下】的落点卡：最新入库首张、全部影视首行首张。
    // 为什么不能用 focusMod 上那个共享的 restoreFocusRequester：它只在
    // "lastFocusedKey == 这张卡 且 resumeFocusDone" 时才挂上去，落点卡未必满足条件
    val latestFirstFocusRequester = remember { FocusRequester() }
    val gridFirstFocusRequester = remember { FocusRequester() }
    // 回顶那一下要把焦点交给续播行「当前完整可见」那一张（#361），单一个第一张的请求器不够用，逐张备好。
    // 继续观看最多 20 条（HIST-3），这张表有上限，不像网格行那样按片库线性涨
    val resumeCardRequesters = remember { HashMap<Int, FocusRequester>() }
    // 一格步长（卡宽 + 卡间距，px）由续播行量完报上来；没量到之前回顶照旧交第一张（等价改造前行为）
    var resumeCardStride by remember { mutableIntStateOf(0) }
    // 冷启动资格在首页每次进入组合的那一刻定死（此刻 lastFocusedKey 为空 = 用户还没在首页聚焦过任何卡片）。
    // 不能等到 effect 里现读：用户看完一集回到首页时 continueWatch 由空变非空、抢焦分支又会触发，
    // 与下面的"恢复离开前焦点"两条请求互相打架，焦点落哪取决于谁晚 500ms。
    // 用 remember 而非 rememberSaveable——返回首页时必须重新求值，否则会把冷启动那次的答案存回来
    val coldStartCandidate = remember { viewModel.lastFocusedKey == null }
    // 冷启动焦点要落到"继续观看"第一张卡上，就必须先把 view 层焦点拿到手：
    // Compose 的 requestFocus 不抛异常不代表焦点落地（老判据"没抛异常＝成功"会把循环提前收手，
    // 焦点就此悬空），所以每一轮都以"那张卡真的报来了焦点事件"为准，并在请求前补一次宿主 requestFocus
    val composeView = LocalView.current
    // 窗口焦点是否在本应用手上。老盒子首装后首启，窗口焦点可能比首帧晚几十秒才给过来，
    // 期间任何 requestFocus 都不会落地；把它当作 effect 的键，焦点一到就重新起跑，不再靠盲重试碰运气
    var windowFocused by remember { mutableStateOf(composeView.hasWindowFocus()) }
    DisposableEffect(composeView) {
        val observer = composeView.viewTreeObserver
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { windowFocused = it }
        if (observer.isAlive) observer.addOnWindowFocusChangeListener(listener)
        onDispose { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
    }
    // 滚动位置跨导航保留：这条职责原先由 gridShown 的 rememberSaveable 扛，删了它必须接住。
    // 用 Saver 让 LazyListState 以"离开时的第一个可见项+偏移"作为**构造初值**（不是启动后再滚一次，
    // 否则回首页会先跳顶再闪回）；foundation 1.6.1 还没有 rememberLazyListState，只能这样手搭。
    // 这条同时是深层卡焦点恢复的载体之一，另一条是恢复循环里的 scrollToItem，两条并存的原因写在那处
    val homeListState = rememberSaveable(saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0)
    }
    val homeScope = rememberCoroutineScope()
    // ---- 横向滚动位：滚出视口的 item 会被卸载，组件内 remember 随之复位，所以留在本层 ----
    // 轮播位随轮播职责下沉到 HomeBannerSection（见其 KDoc）；继续观看行的滚动位因回顶按钮也读它、留在本层
    val resumeHScroll = rememberSaveable("resumeHScroll", saver = HorizontalScrollSaver) { ScrollState(0) }
    LaunchedEffect(continueWatchState.size, windowFocused) {
        if (coldStartCandidate && !viewModel.resumeFocusDone && continueWatchState.isNotEmpty()) {
            // 高亮先亮起来，抢焦循环在后台跑：触摸模式下这棵焦点树可以整棵不响应（实测 30 次全部
            // req=ok 却零个节点报到 hasFocus），循环要跑满 ≈19 秒才认输。老人一进首页要看的就这一圈框，
            // 不该为它等 19 秒；焦点真落上来时 onFocusEvent 会把它交棒给真焦点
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
    // 先滚后聚焦：Lazy 化后那张卡可能根本没被组合，直接 requestFocus 会抛异常（这正是当年判定"Lazy 不可用"
    // 的现象）。所以每轮都先把目标行滚进视口（幂等），再要 view 层焦点，再请求。
    // 成功判据仍然只认"那张卡真的报来焦点事件"——requestFocus 不抛异常不算成功（memory #17：
    // Android 9 上窗口根 View 可能长时间没有 view 层焦点，请求会静默失效）
    // 焦点事件计数器：lastFocusedKey 只记"是哪张卡"、失焦不清，单看它分不清"焦点真落上了"和"什么都没发生"。
    // 补一个只增的计数当正面信号——只在 onFocusEvent 报 hasFocus 时前进，点别的按钮不会前进，不会造出假成功
    val focusEventTick = remember { mutableIntStateOf(0) }
    val restoreFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val key = viewModel.lastFocusedKey
        if (!HomeFocusRestore.shouldRestoreFocus(coldStartCandidate, viewModel.resumeFocusDone) || key == null) {
            return@LaunchedEffect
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
            // 项3：瞬时 scrollToItem → 动画 animateScrollToItem（foundation 1.6.1 无 animationSpec 重载，走内置 spring）
            if (target != null) homeListState.animateScrollToItem(target)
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
    // 提示条到点自己消失（下架提示由详情页/播放器退回时点亮，断网提示不走这条——它由网络状态决定去留）
    LaunchedEffect(noticeState.notice) {
        if (noticeState.notice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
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
    suspend fun centerFocusedRow(focusKey: String) {
        val itemKey = HomeRowCenter.itemKeyFor(focusKey, viewModel.uiState.value.catalogIds)
            ?: return
        val info = homeListState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == itemKey } ?: return
        val delta = HomeRowCenter.scrollDelta(item.offset, item.size, info.viewportSize.height) ?: return
        // 一格以内的抖动不值得动页面：同一行内左右走位每次都命中这里
        if (abs(delta) <= 1) return
        homeListState.scrollBy(delta.toFloat())
    }

    // 每张可聚焦卡挂此 modifier：记录焦点位置；组合时若命中"上次焦点键"则挂恢复请求。
    // 必须 remember：每次重组新建 lambda 会让下游卡片的入参永不相等，整棵首页树（含网格上百张卡）
    // 随任意一次 state 变化全量重组；lambda 内部是调用时现读 VM，语义不变
    val focusMod: (String) -> Modifier = remember(viewModel) {
        { key ->
            Modifier
                .onFocusEvent {
                    if (it.hasFocus) {
                        viewModel.lastFocusedKey = key
                        focusEventTick.intValue += 1
                        homeScope.launch { centerFocusedRow(key) }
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
    }

    /**
     * 横向栏【下】的落地过程。成功判据与恢复焦点那套一致：只认"目标卡真的报来焦点事件"
     * （focusEventTick 前进 + lastFocusedKey 就是目标），requestFocus 不抛异常不算成功。
     */
    suspend fun landOnRail(landing: RailLanding) {
        val requester = if (landing.target == RailTarget.Latest)
            latestFirstFocusRequester else gridFirstFocusRequester
        val tickAtEntry = focusEventTick.intValue
        for (attempt in 1..RAIL_DOWN_ATTEMPTS) {
            // 首轮不滚：目标栏已经在视口里时，整页被推一格本身就是异动
            if (attempt > 1) homeListState.animateScrollToItem(landing.scrollToItem)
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

    // 两条横向行的【下】由这里接管（取证 2026-10-18-q3-q4-focus：栏内卡片高度不等、下一节又尚未
    // 被 LazyColumn 组合时，几何【下】会退到同一行里底边最低的那张，用户因此走不出这一栏）。
    // 算不出落点（下一栏是空的、或焦点根本不在栏里）就返回 false 交回默认分发，绝不吞键。
    // 必须 remember：否则每次重组都新建 Modifier，两个行容器的入参永不相等、跟着整页重组
    val railDownMod = remember(viewModel) {
        Modifier.onPreviewKeyEvent { event ->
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
            homeScope.launch { landOnRail(landing) }
            true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 一键回顶：轮播那一格完全滚出视口才出现（贴顶时按它没有意义，还白占一个焦点位）。
        // 断网提示条占掉第 0 格、轮播右移到第 2 格，阈值必须跟着移，否则断网态刚动就冒按钮
        val bannerItemSlot = if (isOnline) BACK_TO_TOP_AFTER_ITEMS else BACK_TO_TOP_AFTER_ITEMS + 1
        val showBackToTop by remember(bannerItemSlot) {
            derivedStateOf { homeListState.firstVisibleItemIndex > bannerItemSlot }
        }
        when {
            loadingState.isInitializing -> HomeInitializingView(isOnline)
            loadingState.isLoading -> HomeLoadingView()
            loadingState.errorMessage != null -> HomeErrorView(
                message = loadingState.errorMessage ?: "加载失败",
                onRetry = viewModel::retryLoad
            )

            else -> {
                val rowCount = HomeGrid.gridRowCount(contentState.catalogIds.size)
                // 整页一个 LazyColumn：组合数与片库大小彻底解耦（改造前 876 部全组合＝55.5MB 底座）。
                // 横向 24dp 仍由各 item 自带（contentPadding 只给底部，否则和区块自带的 24dp 叠成双重缩进）
                LazyColumn(
                    state = homeListState,
                    contentPadding = PaddingValues(bottom = 40.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    // 断网只影响海报与播放，本地片库照常浏览：顶部提示条告知，不拦路
                    if (!isOnline) {
                        item(key = "offlineNotice") {
                            NoticeBanner(
                                text = "网络已断开，海报与播放暂不可用，影视列表仍可正常浏览",
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                            )
                        }
                    }

                    item(key = "title") {
                        // 设置入口与标题同一格（用户裁定：不要一直悬浮在右上角，跟着页面滚）。
                        // 必须待在 title 这一格内部而不是另起一个 item——页头恒在三项的口径
                        // （HomeGrid.headerItemCount）是按格数算的，多一格就让网格行下标整体漂移
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(start = 24.dp, top = 24.dp)
                            )
                            SettingsChip(
                                onClick = onOpenSettings,
                                modifier = Modifier
                                    .padding(end = 24.dp, top = 20.dp)
                                    .then(focusMod("settings"))
                            )
                        }
                    }

                    item(key = "banner") {
                        // 轮播的滚动位/页宽/焦点态/挂载态/离开页码 + 自动轮换与恢复贴位两条副作用
                        // 已随轮播职责整体下沉到 HomeBannerSection 的 remember，这里只做接线
                        HomeBannerSection(
                            videos = contentState.featured,
                            onVideoClick = onVideoClick,
                            bannerFocusMod = focusMod("banner"),
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
                        )
                    }

                    if (continueWatchState.isNotEmpty()) {
                        item(key = HomeRowCenter.ITEM_CONTINUE_WATCH) {
                            ContinueWatchRow(
                                items = continueWatchState,
                                onResume = onResumeWatch,
                                // 每张卡各备一个请求器：回顶那一下要按横向滚动位挑「当前完整可见那张」（#361）。
                                // 第 0 张仍交回 resumeFocusRequester，冷启动那条分支一个字不动
                                cardRequesterAt = { index ->
                                    if (index == 0) resumeFocusRequester
                                    else resumeCardRequesters.getOrPut(index) { FocusRequester() }
                                },
                                onCardStride = { resumeCardStride = it },
                                // 焦点还没落上来的那一段，这张卡自己按聚焦态画：老人一进首页就看得见"按确定就是它"
                                firstCardForceHighlight = viewModel.coldStartHighlight,
                                focusMod = focusMod,
                                hScrollState = resumeHScroll,
                                modifier = railDownMod
                            )
                        }
                    }

                    item(key = HomeRowCenter.ITEM_LATEST) {
                        HomeLatestSection(
                            videos = contentState.latest,
                            onVideoClick = onVideoClick,
                            focusMod = focusMod,
                            latestFirstFocusRequester = latestFirstFocusRequester,
                            railDownMod = railDownMod,
                        )
                    }

                    if (contentState.catalogIds.isNotEmpty()) {
                        // 逐像素对齐改造前：AllVideosGrid 外层 padding(horizontal=24, vertical=24)
                        // + 标题自身 padding(top=20, bottom=8) ⇒ 标题上边距 24+20=44，标题到第一行 8，
                        // 最后一行到下边距 24；行与行之间原来靠 spacedBy(16)，现在逐行自己补
                        item(key = "gridTitle") {
                            Text(
                                text = "全部影视 (${contentState.catalogIds.size}部)",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier
                                    .padding(start = 24.dp, end = 24.dp, top = 44.dp, bottom = 8.dp)
                            )
                        }
                        items(
                            count = rowCount,
                            key = { rowIndex -> HomeRowCenter.ITEM_GRID_ROW_PREFIX + rowIndex },
                            contentType = { "gridRow" }
                        ) { rowIndex ->
                            // 每行最后一张卡挂一个按行号存起来的 requester：只有这一行被组合时它才挂载，
                            // 所以回顶按钮按【左】时先现取、取不到（行已回收）再滚回来重取
                            val escape = rowEscapeRequesters.getOrPut(rowIndex) { FocusRequester() }
                            // 这一行的格子：id 来自全量目录（序/滤/计数都由它权威决定），卡面按全局下标
                            // 从分页数据里现取。取到占位（还没加载）也照样顶上这一格——行高与列位不变，
                            // 下一帧卡面到位即换，用户看到的只是那一格先露一帧灰底（O2 裁定）
                            val cards = HomeGrid.rowSlice(contentState.catalogIds, rowIndex).mapIndexed { column, id ->
                                catalogItems[HomeGrid.cardIndex(rowIndex, column)]
                                    ?: VideoBriefDto.placeholder(id)
                            }
                            VideoGridRow(
                                videos = cards,
                                onVideoClick = { onVideoClick(it.id) },
                                focusMod = focusMod,
                                // 最新入库栏按【下】落进网格，落点写死是「首行首张」，所以 requester 只挂那一格
                                firstCardEdgeModifier = if (rowIndex == 0)
                                    Modifier.focusRequester(gridFirstFocusRequester)
                                else Modifier,
                                // 回顶按钮悬浮在网格右下角，本行最右那张卡按右才是它
                                lastColumnEdgeModifier = Modifier
                                    .focusRequester(escape)
                                    .then(if (showBackToTop)
                                        Modifier.focusProperties { right = backToTopFocusRequester }
                                    else Modifier),
                                modifier = Modifier
                                    .padding(
                                        start = 24.dp,
                                        end = 24.dp,
                                        top = if (rowIndex == 0) 0.dp else 16.dp,
                                        bottom = if (rowIndex == rowCount - 1) 24.dp else 0.dp
                                    )
                            )
                        }
                    }
                }
            }
        }

        // 提示条浮在首页顶部而不是随列表滚走：退回首页时焦点会恢复到上次那张卡片并把页面滚下去，
        // 跟着滚走的提示条等于没提示，用户只会以为 App 莫名其妙回了首页
        // 两条叠着一列：片库重建那条常驻、下架那条会被消费掉，谁在都不会让另一条挪位
        HomeNoticeOverlay(noticeState, Modifier.align(Alignment.TopCenter))

        // 右下角悬浮，避开顶部提示条；回顶后焦点交回续播第一张卡，别让它落在即将消失的按钮上
        // 悬浮件不在几何搜索候选里，进出都只能自己接：入口由每行最后一张卡的 right 边挂，出口见下面 onPreviewKeyEvent
        if (showBackToTop) {
            BackToTopButton(
                onClick = {
                    homeScope.launch {
                        viewModel.lastFocusedKey = null
                        homeListState.animateScrollToItem(0, 0)
                        // 焦点交给「当前完整可见那张」而不是第一张：第一张这时在视口左侧外，焦点系统
                        // 会对它做 bringIntoView，整条继续观看行被拖回第 1 张（R5③ 补测：改造前后两包
                        // 同现＝存量缺口，#361）。第 0 张仍走 resumeFocusRequester，冷启动那条分支不动
                        val count = viewModel.uiState.value.continueWatch.size
                        val index =
                            HomeBackToTopFocus.visibleIndex(resumeHScroll.value, resumeCardStride, count)
                        // 拿不到该下标的 requester 时不抢焦、只记一条 warn——与冷启动那条 resumeFocusRequester
                        // 分支刻意不同：冷启动是首帧卡片还没组合、用户正等着「按确定续播」，值得每 500ms 重试；
                        // 这里返回 null 只可能是该下标从未登记/尚未组合（map 只 getOrPut，Lazy 回收只会让
                        // requester 脱离、containsKey 仍为 true），重试只会再把用户正看的视口拖一次；
                        // 而回落到第 0 张会重演 #361（行被拖回首张）
                        val requesterIndex = HomeBackToTopFocus.requestableIndex(
                            index = index,
                            hasPerCardRequester = resumeCardRequesters.containsKey(index)
                        )
                        if (requesterIndex == null) {
                            Log.w(TAG_FOCUS, "回顶聚焦 目标卡未组合 idx=$index count=$count")
                            return@launch
                        }
                        val requester = if (requesterIndex == 0) resumeFocusRequester
                        else resumeCardRequesters.getValue(requesterIndex)
                        delay(FOCUS_LAND_CHECK_MS)
                        if (!composeView.isFocused) composeView.requestFocus()
                        val req = runCatching { requester.requestFocus() }
                        PerfLog.d(
                            TAG_FOCUS,
                            "回顶聚焦 idx=" + index + "/" + count +
                                " scroll=" + resumeHScroll.value + " stride=" + resumeCardStride +
                                " req=" + (if (req.isSuccess) "ok" else req.exceptionOrNull()?.javaClass?.simpleName)
                        )
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 32.dp, bottom = 40.dp)
                    .focusRequester(backToTopFocusRequester)
                    // 【左】离开回顶按钮，落回进按钮那一行的最右一张卡。
                    // 悬浮件不在几何搜索的候选里，所以这条出口只能自己接管按键；
                    // 算不出行号（焦点键是页头项/已失效）或那一行没备好 requester 时返回 false 交回默认分发，
                    // 绝不吞键——吞了用户会觉得遥控器坏了
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.DirectionLeft || event.type != KeyEventType.KeyDown)
                            return@onPreviewKeyEvent false
                        val snapshot = viewModel.uiState.value
                        val rowIndex = HomeGrid.focusKeyToRowIndex(
                            viewModel.lastFocusedKey,
                            snapshot.catalogIds
                        )
                        val escape = rowIndex?.let { rowEscapeRequesters[it] }
                        if (escape == null) return@onPreviewKeyEvent false
                        homeScope.launch {
                            if (runCatching { escape.requestFocus() }.isSuccess) {
                                PerfLog.d(TAG_FOCUS, "backToTop→grid row=$rowIndex 直达")
                                return@launch
                            }
                            // 那一行已被 Lazy 回收，requester 没挂载（requestFocus 抛 IllegalStateException）：
                            // 先把该行滚进视口让它重新挂载，再要一次
                            val headerCount = HomeGrid.headerItemCount(HomeGrid.headerFlags(snapshot))
                            homeListState.animateScrollToItem(HomeGrid.rowItemIndex(headerCount, rowIndex))
                            delay(FOCUS_LAND_CHECK_MS)
                            val second = runCatching { escape.requestFocus() }
                            PerfLog.d(
                                TAG_FOCUS,
                                "backToTop→grid row=$rowIndex 滚后${if (second.isSuccess) "命中" else "仍失败"}"
                            )
                        }
                        true
                    }
            )
        }
    }
}

/** 首页设置入口（跟在标题那一格里，随页面滚动） */
@Composable
private fun SettingsChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val chipScale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1.0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "settingsChipScale"
    )
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(chipScale)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
        )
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

/** 顶部大卡轮播：无焦点时自动轮换，确定键进详情（对齐腾讯/爱奇艺TV端首页）。
 *  横向滚动位 / 焦点态由调用方持有——整页 Lazy 化后这一项会随滚动进出组合，
 *  内部 remember 一复位就丢页码、丢焦点态、丢轮换计时。
 *  分页载体用 Row+horizontalScroll 而不是 HorizontalPager（见调用处 DIAG-C 说明） */
@Composable
private fun FeaturedBanner(
    videos: List<VideoBriefDto>,
    onVideoClick: (Long) -> Unit,
    hScroll: ScrollState,
    onPageWidth: (Int) -> Unit,
    focused: Boolean,
    onFocusChange: (Boolean) -> Unit,
    bannerFocusMod: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    if (videos.isEmpty()) return
    var widthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val currentPage =
        if (widthPx > 0) (hScroll.value / widthPx).coerceIn(0, videos.lastIndex) else 0

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .then(bannerFocusMod)
                .clip(RoundedCornerShape(16.dp))
                .onFocusChanged { onFocusChange(it.hasFocus) }
        ) {
            val pageWidth = maxWidth
            val maxHeightPx = (maxHeight.value * density.density).roundToInt()
            SideEffect {
                val px = density.run { pageWidth.roundToPx() }
                if (px != widthPx) {
                    widthPx = px
                    onPageWidth(px)
                }
            }
            Row(modifier = Modifier.horizontalScroll(hScroll)) {
                videos.forEach { video ->
                    Box(
                        modifier = Modifier
                            .width(pageWidth)
                            .fillMaxHeight()
                            .clickable { onVideoClick(video.id) }
                    ) {
                        // 蓝图 S3：按实际渲染像素声明 size()——每个页面 = maxWidth（pageWidth）× maxHeight，
                        // 竖版海报缩放后不再对原图全量解码。渲染尺寸不变（同 Fit 同 Modifier）故 UI 不变。
                        // （海报为竖版：直接 Crop 会裁成中间一条；保持单图 Fit 完整居中 + 底部渐变，不恢复暗化 Crop 双层——同图解码两次、双 bitmap 是浪费）
                        val bannerWPx = density.run { pageWidth.roundToPx() }
                        val bannerHPx = maxHeightPx
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(video.coverUrl)
                                .size(bannerWPx, bannerHPx)
                                .build(),
                            contentDescription = video.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000))))
                                .padding(start = 28.dp, end = 28.dp, bottom = 20.dp)
                        ) {
                            Column {
                                Text(
                                    text = video.title,
                                    style = MaterialTheme.typography.displaySmall,
                                    color = Color.White,
                                    maxLines = 1
                                )
                                Text(
                                    text = listOfNotNull(video.year, video.category, video.episodeCount.takeIf { it > 0 }?.let { "${it}集" })
                                        .joinToString(" · ") + " 按【确定】开始观看",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 1
                                )
                            }
                        }
                        if (focused) {
                            // 项1：轮播卡取消金色描边，改背景亮度偏移（暗色遮罩）作焦点线索
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0x33000000))
                            )
                        }
                    }
                }
            }
        }
        if (videos.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                videos.forEachIndexed { index, _ ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(if (index == currentPage) 12.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (index == currentPage) MaterialTheme.colorScheme.secondary
                                else Color.White.copy(alpha = 0.35f)
                            )
                    )
                }
            }
        }
    }
}

/**
 * 轮播横幅分区：把原先塞在主组合里的轮播状态与副作用——滚动位、页宽、焦点态、挂载态、离开页码记录，
 * 以及「记页码」「5 秒自动轮换」「重挂贴位」三条副作用——整体归于本子组件自己的 remember。
 *
 * 这些状态只被轮播分区读写（grep 全命中均在其自身区间），下沉不打断全局焦点引擎：
 * 焦点经 `bannerFocusMod` 从调用方透传进来，本组件不持有焦点恢复状态，行为与改前一致。
 */
@Composable
private fun HomeBannerSection(
    videos: List<VideoBriefDto>,
    onVideoClick: (Long) -> Unit,
    bannerFocusMod: Modifier,
    modifier: Modifier = Modifier,
) {
    val bannerScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    // 一页的宽度（px），由轮播量完报上来；没量到之前不翻页，也不按页码贴位
    var bannerPageWidth by remember { mutableIntStateOf(0) }
    // 轮播焦点态：自动轮换要跟着焦点停/走，焦点态留在 FeaturedBanner 内部就一起被复位
    var bannerFocused by remember { mutableStateOf(false) }
    // 轮播项当前是否挂在 LazyColumn 里：item 被回收后本层 state 仍活着，但没有布局在跑，
    // 继续推页码等于往一个没有消费方的 state 里写，还会把随后那条「离开时那一页」的兜底记录一起污染
    var bannerMounted by remember { mutableStateOf(false) }
    // 兜底：卸载重挂后滚动位能否自持，跨 foundation 版本表现不一致，不能假定一定保住。
    // 这里另记一份「离开时那一页」，重挂时按它贴回去（设备轮第 4 项没触发就是白备，不作为失败）
    var lastBannerPage by remember { mutableStateOf(0) }

    // 挂载态由本分区自己报：轮换循环只有在这里为 true 时才允许写滚动位
    DisposableEffect(Unit) {
        bannerMounted = true
        onDispose { bannerMounted = false }
    }
    // 记录「离开时那一页」要在组合期之外读页码：LaunchedEffect 的键是组合期状态读取，
    // 会让本层订阅页码变化、轮播每 5 秒就把整页重组一遍
    LaunchedEffect(bannerScroll, bannerPageWidth) {
        snapshotFlow { if (bannerPageWidth > 0) bannerScroll.value / bannerPageWidth else 0 }
            .collect { lastBannerPage = it }
    }
    // 焦点未落在轮播上时 5 秒自动轮换（对齐主流TV端banner行为）。效果跟着滚动位一起上移，
    // 否则轮播项一被卸载计时就断，深翻再回顶等于重新开始 5 秒
    LaunchedEffect(videos.size, bannerFocused, bannerMounted, bannerPageWidth) {
        val width = bannerPageWidth
        while (isActive && bannerMounted && !bannerFocused && width > 0) {
            delay(5_000)
            // 页数现读并在取模前复查：delay 期间静默刷新可能把 featured 清空，%0 会抛 ArithmeticException
            val pages = videos.size
            if (pages > 1) bannerScroll.animateScrollTo((((bannerScroll.value / width) + 1) % pages) * width)
        }
    }
    // 兜底：轮播项重新进入组合时若页码和记录不一致，按记录那页贴回去（T3 记的 lastBannerPage）
    LaunchedEffect(bannerScroll, bannerPageWidth) {
        val width = bannerPageWidth
        val page = lastBannerPage
        if (width > 0 && bannerScroll.value != page * width) bannerScroll.scrollTo(page * width)
    }
    FeaturedBanner(
        videos = videos,
        onVideoClick = onVideoClick,
        hScroll = bannerScroll,
        onPageWidth = { bannerPageWidth = it },
        focused = bannerFocused,
        onFocusChange = { bannerFocused = it },
        bannerFocusMod = bannerFocusMod,
        modifier = modifier
    )
}

/**
 * 「最新入库」栏目分区。整栏的横向滚动位只在本分区读写，下沉为本组件自己的 remember；
 * 与首页全局焦点引擎无耦合——分配焦点仍经 [focusMod] 与 [latestFirstFocusRequester] 从调用方透传。
 */
@Composable
private fun HomeLatestSection(
    videos: List<VideoBriefDto>,
    onVideoClick: (Long) -> Unit,
    focusMod: (String) -> Modifier,
    latestFirstFocusRequester: FocusRequester,
    railDownMod: Modifier,
) {
    val latestHScroll = rememberSaveable("latestHScroll", saver = HorizontalScrollSaver) { ScrollState(0) }
    SectionRow(
        title = "最新入库",
        videos = videos,
        onVideoClick = { onVideoClick(it.id) },
        cardModifier = { focusMod(HomeRailFocus.LATEST_PREFIX + it.id) },
        firstCardModifier = Modifier.focusRequester(latestFirstFocusRequester),
        hScrollState = latestHScroll,
        // 项1：首页三栏按页取消金色焦点环，缩放+白底标题条仍作焦点线索
        focusRing = false,
        modifier = railDownMod,
    )
}

/** 继续观看一格的卡间距：Row 的 spacedBy 与报给调用方的步长换算共用这一个数，别写两遍 */
private val ResumeCardSpacing = 16.dp

/** 横向滚动位的可保存容器：ScrollState 本身不参与 Saveable，但它持有一个 value 可以直接存下来 */
private val HorizontalScrollSaver = Saver<ScrollState, Int>(
    save = { it.value },
    restore = { ScrollState(it) }
)

@Composable
private fun ContinueWatchRow(
    items: List<ProgressItemDto>,
    onResume: (videoId: Long, episodeIndex: Int, positionSec: Int) -> Unit,
    /** 第 index 张卡的焦点请求器：回顶时按横向滚动位挑其中一张（#361），冷启动只用到第 0 张 */
    cardRequesterAt: (Int) -> FocusRequester?,
    /** 量出一格步长（卡宽 + 卡间距，px）后报给调用方，换算「当前可见那张」要用 */
    onCardStride: (Int) -> Unit,
    firstCardForceHighlight: Boolean = false,
    focusMod: (String) -> Modifier = { Modifier },
    hScrollState: ScrollState? = null,
    modifier: Modifier = Modifier
) {
    val localScrollState = rememberScrollState()
    // 一格步长 = 量出来的卡宽 + 卡间距。卡宽不写第二遍：卡片改宽度时这里跟着动。
    // 调用方拿它把横向滚动位换算成「当前完整可见那张」的下标（#361）
    var cardWidthPx by remember { mutableIntStateOf(0) }
    val spacingPx = with(LocalDensity.current) { ResumeCardSpacing.roundToPx() }
    LaunchedEffect(cardWidthPx, spacingPx) {
        if (cardWidthPx > 0) onCardStride(cardWidthPx + spacingPx)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "继续观看",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp)
        )
        // 手动 Row+全量组合：LazyRow 屏外卡片不组合，焦点恢复 requestFocus 会抛异常；Row 配 horizontalScroll 可 bringIntoView
        Row(
            modifier = Modifier
                .horizontalScroll(hScrollState ?: localScrollState)
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(ResumeCardSpacing)
        ) {
            items.forEachIndexed { index, item ->
                val cardRequester = cardRequesterAt(index)
                VideoCard(
                    video = VideoBriefDto(
                        id = item.videoId,
                        title = item.title,
                        coverUrl = item.coverUrl
                    ),
                    badge = "看到第${item.episodeIndex}集",
                    onClick = { onResume(item.videoId, item.episodeIndex, item.positionSec) },
                    forceFocused = index == 0 && firstCardForceHighlight,
                    // 项1：继续观看栏按页取消金色焦点环
                    focusRing = false,
                    modifier = Modifier
                        .width(180.dp)
                        .then(
                            if (index == 0) Modifier.onSizeChanged { cardWidthPx = it.width }
                            else Modifier
                        )
                        .then(
                            if (cardRequester != null) Modifier.focusRequester(cardRequester)
                            else Modifier
                        )
                        .then(focusMod(HomeRailFocus.RESUME_PREFIX + item.videoId))
                )
            }
        }
    }
}

/** 网格的一行：最多 5 张卡，卡片等宽、末列接边到回顶按钮，不满 5 格用等高空 Box 占位保持等宽。
 *  改造前这些行由 AllVideosGrid 在一个 Column 里逐行组合，现在每行是一个 LazyColumn item——
 *  行内仍是 weight(1f) 等宽 + spacedBy(16) 的排布，卡片宽度随 [HomeGrid.COLUMNS] 变化 */
@Composable
private fun VideoGridRow(
    videos: List<VideoBriefDto>,
    onVideoClick: (VideoBriefDto) -> Unit,
    focusMod: (String) -> Modifier = { Modifier },
    lastColumnEdgeModifier: Modifier = Modifier,
    firstCardEdgeModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        for (colIndex in 0 until HomeGrid.COLUMNS) {
            val video = videos.getOrNull(colIndex)
            if (video != null) {
                VideoCard(
                    video = video,
                    onClick = { onVideoClick(video) },
                    // 项1：全部影视网格按页取消金色焦点环
                    focusRing = false,
                    modifier = Modifier
                        .weight(1f)
                        // 第一列单独接一条：最新入库栏按【下】要落进网格，落点就是首行首张
                        .then(if (colIndex == 0) firstCardEdgeModifier else Modifier)
                        // 挂在本行**实际存在的最后一张**卡上，不是写死第 5 列：末行不满五张时，
                        // 最右边那张才是"按右进回顶、按左回网格"的那一格（回顶按钮就在它右边）
                        .then(if (colIndex == videos.size - 1) lastColumnEdgeModifier else Modifier)
                        .then(focusMod(HomeGrid.GRID_PREFIX + video.id))
                )
            } else {
                // 空单元格占位，保持等宽
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(200.dp)
                )
            }
        }
    }
}

/** 顶部提示条：断网与下架共用一套视觉语言——只告知，不拦路 */
@Composable
private fun NoticeBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF3A2B18),
        border = BorderStroke(1.dp, Color(0xFFE6A23C))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE6A23C))
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFE6A23C)
            )
        }
    }
}

/** 首次启动采集中：整页居中，含进度指示与上下文文案（断网时提示连网后自动继续） */
@Composable
private fun HomeInitializingView(isOnline: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize()
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text(
            text = "正在初始化片库...",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 16.dp)
        )
        Text(
            text = if (isOnline) "首次启动需要采集数据，请稍候"
            else "网络未连接，连网后将自动继续采集",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** 加载中：仅一个居中进度指示器 */
@Composable
private fun HomeLoadingView() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

/** 加载失败：错误文案 + 重试按钮 */
@Composable
private fun HomeErrorView(message: String, onRetry: () -> Unit) {
    ErrorHint(message = message, onRetry = onRetry)
}

/**
 * 浮动提示条覆盖层：贴顶居中，不随列表滚动。
 * 片库重建（常驻）与下架（一次性）两条叠在同一列，谁在都不会让另一条挪位。
 */
@Composable
private fun HomeNoticeOverlay(state: HomeNoticeState, modifier: Modifier) {
    Column(modifier = modifier) {
        state.libraryRecovery?.let { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier.padding(start = 24.dp, end = 160.dp, top = 12.dp, bottom = 0.dp)
            )
        }
        state.notice?.let { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier
                    // 右侧留出设置按钮的位子，两条都贴顶就会叠在一起
                    .padding(start = 24.dp, end = 160.dp, top = 12.dp, bottom = 12.dp)
            )
        }
    }
}
