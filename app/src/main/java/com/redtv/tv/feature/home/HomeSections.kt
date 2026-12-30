package com.redtv.tv.feature.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.unit.dp
import com.redtv.tv.R
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.components.GlassButton
import com.redtv.tv.ui.components.SectionRow
import com.redtv.tv.ui.components.SectionTitle
import com.redtv.tv.ui.components.VideoCard
import com.redtv.tv.ui.theme.LocalMotionEnabled
import com.redtv.tv.ui.theme.Motion
import com.redtv.tv.ui.theme.RedtvTokens
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/** 继续观看一格的卡间距：Row 的 spacedBy 与报给调用方的步长换算共用这一个数，别写两遍 */
private val ResumeCardSpacing = 20.dp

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
internal data class HomeContentScope(
    val isOnline: Boolean,
    val contentState: HomeContentState,
    val continueWatchState: List<ProgressItemDto>,
    /** 网格卡面按全局下标从分页数据现取（调用方持有 Paging 状态，见 HomeScreen 的 R1 口径） */
    val cardAt: (rowIndex: Int, columnInRow: Int, id: Long) -> CatalogCard,
    val onRetryPage: () -> Unit,
    val onReloadCard: () -> Unit,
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
    val onOpenSearch: () -> Unit = {},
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
                    text = stringResource(R.string.home_offline_notice),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
            }
        }

        item(key = "title") {
            HomeHeader(onOpenSettings = scope.onOpenSettings, onOpenSearch = scope.onOpenSearch, focusMod = scope.focusMod)
        }

        item(key = "banner") {
            // 轮播的滚动位/页宽/焦点态/挂载态/离开页码 + 自动轮换与恢复贴位两条副作用
            // 已随轮播职责整体下沉到 HomeBannerSection 的 remember，这里只做接线
            HomeBannerSection(
                videos = scope.contentState.featured,
                onVideoClick = scope.onVideoClick,
                bannerFocusMod = scope.focusMod("banner"),
                modifier = Modifier.padding(horizontal = RedtvTokens.PageHorizontal, vertical = 20.dp)
            )
        }

        if (scope.continueWatchState.isNotEmpty()) {
            item(key = HomeRowCenter.ITEM_CONTINUE_WATCH) {
                ContinueWatchRow(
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
            HomeLatestSection(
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
                onRetryPage = scope.onRetryPage,
                onReloadCard = scope.onReloadCard,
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
private fun HomeHeader(onOpenSettings: () -> Unit, onOpenSearch: () -> Unit, focusMod: (String) -> Modifier) {
    // 设置入口与标题同一格（用户裁定：不要一直悬浮在右上角，跟着页面滚）。
    // 必须待在 title 这一格内部而不是另起一个 item——页头恒在三项的口径
    // （HomeGrid.headerItemCount）是按格数算的，多一格就让网格行下标整体漂移
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = RedtvTokens.PageHorizontal, top = 24.dp)
        ) {
            // 朱砂印点：品牌唯一的装饰，其余地方保持安静（branding.md：品牌让位内容）
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        Row(
            modifier = Modifier.padding(end = RedtvTokens.PageHorizontal, top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassButton(stringResource(R.string.home_search), onOpenSearch, focusMod(HomeGrid.SEARCH_KEY))
            GlassButton(stringResource(R.string.home_settings), onOpenSettings, focusMod("settings"))
        }
    }
}

/**
 * 「全部影视」网格分区。
 *
 * 必须是 LazyListScope 的扩展而不是普通 Composable：网格行要做成 LazyColumn 的 item 才保持
 * 「只组合视口附近的行」（876 部全组合＝55.5MB 底座）。渲染仍旧逐行交给 [VideoGridRow]。
 */
private fun LazyListScope.CatalogGrid(
    catalogIds: List<Long>,
    cardAt: (rowIndex: Int, columnInRow: Int, id: Long) -> CatalogCard,
    onVideoClick: (Long) -> Unit,
    onRetryPage: () -> Unit,
    onReloadCard: () -> Unit,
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
        SectionTitle(
            title = stringResource(R.string.home_all_videos, catalogIds.size),
            modifier = Modifier.padding(start = RedtvTokens.PageHorizontal, top = 24.dp)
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
        // 空格显示等待或原位重试，不替换整行。
        val cards = HomeGrid.rowSlice(catalogIds, rowIndex).mapIndexed { column, id ->
            cardAt(rowIndex, column, id)
        }
        VideoGridRow(
            videos = cards,
            onVideoClick = onVideoClick,
            onRetryPage = onRetryPage,
            onReloadCard = onReloadCard,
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
                    start = RedtvTokens.PageHorizontal,
                    end = RedtvTokens.PageHorizontal,
                    top = if (rowIndex == 0) 0.dp else 20.dp,
                    bottom = if (rowIndex == rowCount - 1) 24.dp else 0.dp
                )
        )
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
    // 与当前组合共用生命周期，移出列表即取消，手指松开后先等惯性滑动结束。
    val dragged by bannerScroll.interactionSource.collectIsDraggedAsState()
    val motion = LocalMotionEnabled.current
    var lastWidth by rememberSaveable { mutableIntStateOf(0) }
    var forward by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(bannerPageWidth, videos.size, dragged, bannerFocused, motion) {
        val width = bannerPageWidth
        val count = videos.size
        if (width <= 0 || count < 2 || dragged) return@LaunchedEffect
        snapshotFlow { bannerScroll.isScrollInProgress }.first { !it }
        val resizing = lastWidth > 0 && lastWidth != width
        val page = bannerPosition(bannerScroll.value, if (resizing) lastWidth else width, count).roundToInt()
        lastWidth = width
        if (resizing || !motion) {
            bannerScroll.scrollTo(page * width)
        } else if (bannerScroll.value != page * width) {
            bannerScroll.animateScrollTo(page * width, Motion.spec(Motion.Content))
        }
        if (!motion || bannerFocused) return@LaunchedEffect
        // 两端折返，每次只走一页。手动拖动、聚焦或改变窗口大小都会取消本轮计时。
        while (isActive) {
            delay(5_000)
            if (bannerScroll.isScrollInProgress) continue
            val current = bannerPosition(bannerScroll.value, width, count).roundToInt()
            if (current == count - 1) forward = false
            if (current == 0) forward = true
            val next = current + if (forward) 1 else -1
            bannerScroll.animateScrollTo(next * width, Motion.spec(Motion.Scroll))
        }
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
        title = stringResource(R.string.home_latest),
        videos = videos,
        onVideoClick = { onVideoClick(it.id) },
        cardModifier = {
            focusMod(HomeRailFocus.LATEST_PREFIX + it.id)
                .testTag("home-latest-video-${it.id}")
        },
        firstCardModifier = Modifier.focusRequester(latestFirstFocusRequester),
        hScrollState = latestHScroll,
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
    firstCardForceHighlight: Boolean,
    focusMod: (String) -> Modifier,
    hScrollState: ScrollState,
    modifier: Modifier
) {
    // 一格步长 = 量出来的卡宽 + 卡间距。卡宽不写第二遍：卡片改宽度时这里跟着动。
    // 调用方拿它把横向滚动位换算成「当前完整可见那张」的下标（#361）
    var cardWidthPx by remember { mutableIntStateOf(0) }
    val spacingPx = with(LocalDensity.current) { ResumeCardSpacing.roundToPx() }
    LaunchedEffect(cardWidthPx, spacingPx) {
        if (cardWidthPx > 0) onCardStride(cardWidthPx + spacingPx)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        SectionTitle(
            title = stringResource(R.string.home_continue_watch),
            modifier = Modifier.padding(start = RedtvTokens.PageHorizontal)
        )
        // 手动 Row+全量组合：LazyRow 屏外卡片不组合，焦点恢复 requestFocus 会抛异常；Row 配 horizontalScroll 可 bringIntoView
        Row(
            modifier = Modifier
                .horizontalScroll(hScrollState)
                .padding(horizontal = RedtvTokens.PageHorizontal),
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
                    badge = stringResource(R.string.home_resume_badge, item.episodeIndex),
                    onClick = { onResume(item.videoId, item.episodeIndex, item.positionSec) },
                    forceFocused = index == 0 && firstCardForceHighlight,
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
    videos: List<CatalogCard>,
    onVideoClick: (Long) -> Unit,
    onRetryPage: () -> Unit,
    onReloadCard: () -> Unit,
    focusMod: (String) -> Modifier = { Modifier },
    lastColumnEdgeModifier: Modifier = Modifier,
    firstCardEdgeModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        for (colIndex in 0 until HomeGrid.COLUMNS) {
            val slot = videos.getOrNull(colIndex)
            if (slot != null) {
                CatalogVideoCard(
                    card = slot,
                    onVideoClick = onVideoClick,
                    onRetryPage = onRetryPage,
                    onReloadCard = onReloadCard,
                    modifier = Modifier
                        .weight(1f)
                        // 第一列单独接一条：最新入库栏按【下】要落进网格，落点就是首行首张
                        .then(if (colIndex == 0) firstCardEdgeModifier else Modifier)
                        // 挂在本行**实际存在的最后一张**卡上，不是写死第 5 列：末行不满五张时，
                        // 最右边那张才是"按右进回顶、按左回网格"的那一格（回顶按钮就在它右边）
                        .then(if (colIndex == videos.size - 1) lastColumnEdgeModifier else Modifier)
                        .then(focusMod(HomeGrid.GRID_PREFIX + slot.video.id))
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

/** 加载时仍是同一个可聚焦格子，方向键可以通过，确定键不能打开占位。 */
@Composable
internal fun CatalogVideoCard(
    card: CatalogCard,
    onVideoClick: (Long) -> Unit,
    onRetryPage: () -> Unit,
    onReloadCard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = when (card.action) {
        CatalogAction.Open -> card.video.title
        CatalogAction.Loading -> stringResource(R.string.home_catalog_loading)
        CatalogAction.Retry, CatalogAction.Reload -> stringResource(R.string.home_catalog_retry)
    }
    // 按下确定时仍在加载，即使松开时已经出片名，也不要把同一次按键交给新卡。
    var suppressConfirm by remember(card.video.id) { mutableStateOf(false) }
    val guarded = modifier.onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) {
            return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            suppressConfirm = card.action == CatalogAction.Loading
        }
        val consume = suppressConfirm
        if (event.type == KeyEventType.KeyUp) suppressConfirm = false
        consume
    }
    VideoCard(
        video = card.video,
        title = title,
        onClick = {
            when (card.action) {
                CatalogAction.Open -> onVideoClick(card.video.id)
                CatalogAction.Loading -> Unit
                CatalogAction.Retry -> onRetryPage()
                CatalogAction.Reload -> onReloadCard()
            }
        },
        modifier = if (card.action == CatalogAction.Loading) {
            guarded.clearAndSetSemantics {
                contentDescription = title
                disabled()
            }
        } else guarded
    )
}
