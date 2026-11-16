package com.redtv.tv.feature.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.redtv.tv.R
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.components.ErrorHint
import com.redtv.tv.ui.components.SectionRow
import com.redtv.tv.ui.components.VideoCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

/** 继续观看一格的卡间距：Row 的 spacedBy 与报给调用方的步长换算共用这一个数，别写两遍 */
private val ResumeCardSpacing = 16.dp

/** 横向滚动位的可保存容器：ScrollState 本身不参与 Saveable，但它持有一个 value 可以直接存下来 */
internal val HorizontalScrollSaver = Saver<ScrollState, Int>(
    save = { it.value },
    restore = { ScrollState(it) }
)

/**
 * 首页内容态的格子骨架。
 *
 * 只负责 LazyColumn 的项序与「页头恒三项」的口径（见 [HomeGrid.headerItemCount]），
 * 每一格的内容交给六个分区 Composable；状态仍全部由 [HomeScreen] 持有、经参数透传。
 */
/**
 * 首页内容态的参数包（P1-B 收敛）：把原先 HomeContent 的 21 个散参按职责分组收进一个数据类，
 * 调用点只构造一次、签名只收一个参数，避免错配与 lambda 不稳定。
 *
 * 分组：数据（isOnline/contentState/continueWatchState/cardAt）、列表滚动（listState/showBackToTop）、
 * 事件（onVideoClick/onResumeWatch/onOpenSettings/onCardStride）、焦点装置（其余）。
 */
data class HomeContentScope(
    val isOnline: Boolean,
    val contentState: HomeContentState,
    val continueWatchState: List<ProgressItemDto>,
    /** 网格卡面按全局下标从分页数据现取（调用方持有 Paging 状态，见 HomeScreen 的 R1 口径） */
    val cardAt: (rowIndex: Int, columnInRow: Int, id: Long) -> VideoBriefDto,
    val listState: LazyListState,
    val showBackToTop: Boolean,
    val onVideoClick: (Long) -> Unit,
    val onResumeWatch: (videoId: Long, episodeIndex: Int, positionSec: Int) -> Unit,
    val onOpenSettings: () -> Unit,
    val focusMod: (String) -> Modifier,
    val railDownMod: Modifier,
    val resumeFocusRequester: FocusRequester,
    val resumeCardRequesters: MutableMap<Int, FocusRequester>,
    val onCardStride: (Int) -> Unit,
    val firstCardForceHighlight: Boolean,
    val resumeHScroll: ScrollState,
    val latestFirstFocusRequester: FocusRequester,
    val gridFirstFocusRequester: FocusRequester,
    val backToTopFocusRequester: FocusRequester,
    val rowEscapeRequesters: MutableMap<Int, FocusRequester>,
)

@Composable
internal fun HomeContent(
    scope: HomeContentScope,
) {
    // 整页一个 LazyColumn：组合数与片库大小彻底解耦（改造前 876 部全组合＝55.5MB 底座）。
    // 横向 24dp 仍由各 item 自带（contentPadding 只给底部，否则和区块自带的 24dp 叠成双重缩进）
    LazyColumn(
        state = scope.listState,
        contentPadding = PaddingValues(bottom = 40.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // 断网只影响海报与播放，本地片库照常浏览：顶部提示条告知，不拦路
        if (!scope.isOnline) {
            item(key = "offlineNotice") {
                NoticeBanner(
                    text = "网络已断开，海报与播放暂不可用，影视列表仍可正常浏览",
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
            }
        }

        item(key = "title") {
            HomeHeader(onOpenSettings = scope.onOpenSettings, focusMod = scope.focusMod)
        }

        item(key = "banner") {
            // 轮播的滚动位/页宽/焦点态/挂载态/离开页码 + 自动轮换与恢复贴位两条副作用
            // 已随轮播职责整体下沉到 HomeBannerSection 的 remember，这里只做接线
            HomeBannerSection(
                videos = scope.contentState.featured,
                onVideoClick = scope.onVideoClick,
                bannerFocusMod = scope.focusMod("banner"),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
            )
        }

        if (scope.continueWatchState.isNotEmpty()) {
            item(key = HomeRowCenter.ITEM_CONTINUE_WATCH) {
                ResumeRail(
                    items = scope.continueWatchState,
                    onResume = scope.onResumeWatch,
                    // 每张卡各备一个请求器：回顶那一下要按横向滚动位挑「当前完整可见那张」（#361）。
                    // 第 0 张仍交回 resumeFocusRequester，冷启动那条分支一个字不动
                    cardRequesterAt = { index ->
                        if (index == 0) scope.resumeFocusRequester
                        else scope.resumeCardRequesters.getOrPut(index) { FocusRequester() }
                    },
                    onCardStride = scope.onCardStride,
                    // 焦点还没落上来的那一段，这张卡自己按聚焦态画：老人一进首页就看得见"按确定就是它"
                    firstCardForceHighlight = scope.firstCardForceHighlight,
                    focusMod = scope.focusMod,
                    hScrollState = scope.resumeHScroll,
                    modifier = scope.railDownMod
                )
            }
        }

        item(key = HomeRowCenter.ITEM_LATEST) {
            OnlineRail(
                videos = scope.contentState.latest,
                onVideoClick = scope.onVideoClick,
                focusMod = scope.focusMod,
                latestFirstFocusRequester = scope.latestFirstFocusRequester,
                railDownMod = scope.railDownMod,
            )
        }

        if (scope.contentState.catalogIds.isNotEmpty()) {
            CatalogGrid(
                catalogIds = scope.contentState.catalogIds,
                cardAt = scope.cardAt,
                onVideoClick = scope.onVideoClick,
                focusMod = scope.focusMod,
                gridFirstFocusRequester = scope.gridFirstFocusRequester,
                showBackToTop = scope.showBackToTop,
                backToTopFocusRequester = scope.backToTopFocusRequester,
                rowEscapeRequesters = scope.rowEscapeRequesters,
            )
        }
    }
}

/** 页头分区：标题与设置入口同一格（设置跟着页面滚，不悬浮） */
@Composable
private fun HomeHeader(onOpenSettings: () -> Unit, focusMod: (String) -> Modifier) {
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

/** 继续观看分区：卡片渲染与逐卡 requester 都在 [ContinueWatchRow]，这里只做分区接线 */
@Composable
private fun ResumeRail(
    items: List<ProgressItemDto>,
    onResume: (videoId: Long, episodeIndex: Int, positionSec: Int) -> Unit,
    cardRequesterAt: (Int) -> FocusRequester?,
    onCardStride: (Int) -> Unit,
    firstCardForceHighlight: Boolean,
    focusMod: (String) -> Modifier,
    hScrollState: ScrollState,
    modifier: Modifier,
) {
    ContinueWatchRow(
        items = items,
        onResume = onResume,
        cardRequesterAt = cardRequesterAt,
        onCardStride = onCardStride,
        firstCardForceHighlight = firstCardForceHighlight,
        focusMod = focusMod,
        hScrollState = hScrollState,
        modifier = modifier
    )
}

/** 「最新入库」分区：横向滚动位由 [HomeLatestSection] 自己 remember，这里只做分区接线 */
@Composable
private fun OnlineRail(
    videos: List<VideoBriefDto>,
    onVideoClick: (Long) -> Unit,
    focusMod: (String) -> Modifier,
    latestFirstFocusRequester: FocusRequester,
    railDownMod: Modifier,
) {
    HomeLatestSection(
        videos = videos,
        onVideoClick = onVideoClick,
        focusMod = focusMod,
        latestFirstFocusRequester = latestFirstFocusRequester,
        railDownMod = railDownMod,
    )
}

/**
 * 「全部影视」网格分区。
 *
 * 必须是 LazyListScope 的扩展而不是普通 Composable：网格行要做成 LazyColumn 的 item 才保持
 * 「只组合视口附近的行」（876 部全组合＝55.5MB 底座）。渲染仍旧逐行交给 [VideoGridRow]。
 */
private fun LazyListScope.CatalogGrid(
    catalogIds: List<Long>,
    cardAt: (rowIndex: Int, columnInRow: Int, id: Long) -> VideoBriefDto,
    onVideoClick: (Long) -> Unit,
    focusMod: (String) -> Modifier,
    gridFirstFocusRequester: FocusRequester,
    showBackToTop: Boolean,
    backToTopFocusRequester: FocusRequester,
    rowEscapeRequesters: MutableMap<Int, FocusRequester>,
) {
    val rowCount = HomeGrid.gridRowCount(catalogIds.size)
    // 逐像素对齐改造前：AllVideosGrid 外层 padding(horizontal=24, vertical=24)
    // + 标题自身 padding(top=20, bottom=8) ⇒ 标题上边距 24+20=44，标题到第一行 8，
    // 最后一行到下边距 24；行与行之间原来靠 spacedBy(16)，现在逐行自己补
    item(key = "gridTitle") {
        Text(
            text = "全部影视 (${catalogIds.size}部)",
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
        val cards = HomeGrid.rowSlice(catalogIds, rowIndex).mapIndexed { column, id ->
            cardAt(rowIndex, column, id)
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

/**
 * 公告分区：贴顶居中的浮动提示条，不随列表滚动。
 * 具体叠放规则仍由 [HomeNoticeOverlay] 负责（片库重建常驻 + 下架一次性）。
 */
@Composable
internal fun HomeNotice(state: HomeNoticeState, modifier: Modifier) {
    HomeNoticeOverlay(state, modifier)
}

/** 空态分区：初始化中 / 加载中 / 加载失败三选一，与改造前的 when 分支同序同条件 */
@Composable
internal fun HomeEmptyState(
    loadingState: HomeLoadingState,
    isOnline: Boolean,
    onRetry: () -> Unit
) {
    val error = loadingState.errorMessage
    when {
        loadingState.isInitializing -> HomeInitializingView(isOnline)
        loadingState.isLoading -> HomeLoadingView()
        error != null -> HomeErrorView(message = error, onRetry = onRetry)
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
