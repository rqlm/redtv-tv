package com.redtv.tv.feature.detail

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.redtv.tv.R
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.di.rememberAppContainer
import kotlin.math.roundToInt
import com.redtv.tv.ui.components.BackButton
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.ErrorHint
import com.redtv.tv.ui.components.GoneHint
import com.redtv.tv.ui.theme.RedtvTokens
import kotlinx.coroutines.delay

/** 下架提示在本页停留时长：够读完一句话，又不至于让人以为页面卡住 */
private const val GONE_REDIRECT_MS = 1_500L

@Composable
fun DetailScreen(
    videoId: Long,
    onPlay: (episodeIndex: Int, resumeSec: Int, lineKey: String?) -> Unit,
    onBack: () -> Unit,
    onGone: () -> Unit = {},
    viewModel: DetailViewModel = viewModel(key = "detail-$videoId", factory = DetailViewModel.factory(rememberAppContainer(), videoId))
) {
    val state by viewModel.uiState.collectAsState()
    // 进入详情页焦点自动落主操作按钮（TV端惯例，老人拿到遥控器即可直接按确定）
    val playFocus = remember { FocusRequester() }
    // 需求 二.2：从「开始播放」按【下】进选集时焦点跟随选择——落点钉在有观看记录的那一格
    val epDownFocus = remember { FocusRequester() }
    var playHasFocus by remember { mutableStateOf(false) }
    val playFocusModifier = Modifier
        .focusRequester(playFocus)
        .focusProperties { down = epDownFocus }
        .onFocusChanged { playHasFocus = it.hasFocus }
    // 详情页 VM 跨导航存活，从播放器退回来时它仍持有进页那刻的进度，
    // 大按钮会一直写着"开始播放"，按下去把刚看的几十秒冲掉
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshProgress()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.detail) {
        if (state.detail != null) {
            // 按钮要等线路/剧集解析出来才进组合；冷启动时首页的抢焦协程还会再抢几次，
            // 所以必须校验"焦点真的在按钮上"，没拿到就继续争取。
            for (attempt in 0 until 12) {
                delay(80L * (attempt + 1))
                runCatching { playFocus.requestFocus() }
                if (playHasFocus) return@LaunchedEffect
            }
        }
    }

    // 下架条目留在本页就是死路：给一句去向说明，稍停一下让人读到，再退回首页
    LaunchedEffect(state.videoGone) {
        if (state.videoGone) {
            delay(GONE_REDIRECT_MS)
            onGone()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            state.isLoading -> CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center)
            )

            state.videoGone -> GoneHint(title = state.goneTitle)

            state.errorMessage != null -> ErrorHint(
                message = state.errorMessage ?: stringResource(R.string.common_loading_failed),
                onRetry = viewModel::loadDetail
            )

            state.detail != null -> {
                val detail = state.detail!!
                val line = detail.lines.getOrNull(state.selectedLineIndex)
                // 续播那一集只用来写按钮文案和格子标记；按下之后进第几集、从第几秒、
                // 走哪条线全在 ViewModel 放行那一刻现取（需求#3），这里不留快照
                val resumeEp = detail.resumeEpisodeIndex?.takeIf { target ->
                    line?.episodes?.any { it.episodeIndex == target } == true
                }
                DetailOverview(
                    detail = detail,
                    selectedLineIndex = state.selectedLineIndex,
                    resumeEpisode = resumeEp,
                    waitingForSpeedTest = state.waitingForSpeedTest,
                    playFocusModifier = playFocusModifier,
                    episodeDownFocus = epDownFocus,
                    onBack = onBack,
                    onPlay = {
                        viewModel.requestPlay { target ->
                            onPlay(target.episodeIndex, target.resumeSec, target.lineKey)
                        }
                    },
                    onEpisode = { episode ->
                        // 先落标记再进播放器：「看到此集」跟着用户的点选即时走。
                        viewModel.onEpisodeClicked(episode.episodeIndex)
                        viewModel.requestPlay(episode.episodeIndex) { target ->
                            onPlay(target.episodeIndex, target.resumeSec, target.lineKey)
                        }
                    }
                )
            }
        }
    }
}

/** Play controls and episode selection lead the page; long-form synopsis follows them. */
@Composable
internal fun DetailOverview(
    detail: com.redtv.tv.core.data.VideoDetailDto,
    selectedLineIndex: Int,
    resumeEpisode: Int?,
    waitingForSpeedTest: Boolean,
    playFocusModifier: Modifier,
    episodeDownFocus: FocusRequester,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onEpisode: (EpisodeDto) -> Unit,
) {
    val line = detail.lines.getOrNull(selectedLineIndex)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RedtvTokens.PageHorizontal, vertical = 24.dp)
    ) {
        BackButton(onBack = onBack, modifier = Modifier.padding(bottom = 20.dp))
        Row {
            val coverWPx = (210 * LocalDensity.current.density).roundToInt()
            val coverHPx = (300 * LocalDensity.current.density).roundToInt()
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(detail.coverUrl)
                    .size(coverWPx, coverHPx)
                    .build(),
                contentDescription = detail.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(210.dp)
                    .height(300.dp)
                    .clip(RoundedCornerShape(RedtvTokens.RadiusCard))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Column(
                modifier = Modifier.padding(start = 36.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = detail.title,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                // 元信息改成三枚胶囊：年份 / 地区 / 分类各占一格，不再用金色"·"串成一句
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOfNotNull(detail.year, detail.area, detail.category)
                        .filter { it.isNotBlank() }
                        .forEach { MetaChip(it) }
                }
                if (line != null && line.episodes.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BigButton(
                            modifier = playFocusModifier.testTag("detail-play"),
                            text = if (resumeEpisode != null) {
                                stringResource(R.string.detail_play_resume, resumeEpisode)
                            } else {
                                stringResource(R.string.detail_play_start)
                            },
                            onClick = onPlay
                        )
                        val lineHint = if (waitingForSpeedTest) {
                            stringResource(R.string.detail_speed_testing)
                        } else {
                            DetailLineCount.label(detail.lines.size)
                        }
                        lineHint?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.detail_section_episodes),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 28.dp, bottom = 12.dp)
        )
        if (line == null || line.episodes.isEmpty()) {
            Text(
                text = stringResource(R.string.detail_no_episodes),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error
            )
        } else {
            EpisodeGrid(
                episodes = line.episodes,
                currentEpisode = detail.resumeEpisodeIndex,
                downFocus = episodeDownFocus,
                onClick = onEpisode,
                modifier = Modifier.testTag("detail-episodes")
            )
        }

        Text(
            text = stringResource(R.string.detail_section_synopsis),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 32.dp, bottom = 12.dp)
        )
        Text(
            text = detail.description?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.detail_title_fallback_synopsis),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("detail-description")
        )
    }
}

/** 元信息胶囊：浮起表面 + 象牙白字，安静地承载"年份 / 地区 / 分类" */
@Composable
private fun MetaChip(text: String) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

/** 选集 6 列网格（对齐主流TV端），正在看的集打黄字「看到此集」；[downFocus] 挂在当前集那一格上，
 *  让「开始播放」的【下】落点跟随选择（需求 二.2），下标由 [DetailEpisodeFocus.downTargetIndex] 现算 */
@Composable
private fun EpisodeGrid(
    episodes: List<EpisodeDto>,
    currentEpisode: Int?,
    downFocus: FocusRequester,
    modifier: Modifier = Modifier,
    onClick: (EpisodeDto) -> Unit
) {
    val target = DetailEpisodeFocus.downTargetIndex(episodes, currentEpisode)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        episodes.chunked(6).forEachIndexed { row, rowEps ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowEps.forEachIndexed { col, ep ->
                    Box(modifier = Modifier.weight(1f)) {
                        EpisodeButton(
                            ep = ep,
                            isCurrent = ep.episodeIndex == currentEpisode,
                            modifier = if (row * 6 + col == target) Modifier.focusRequester(downFocus) else Modifier,
                            onClick = { onClick(ep) }
                        )
                    }
                }
                // 补齐最后一行的空列，保证格子等宽
                repeat(6 - rowEps.size) { Box(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun EpisodeButton(ep: EpisodeDto, isCurrent: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val epScale by animateFloatAsState(
        targetValue = if (focused) RedtvTokens.ScaleFocused else 1.0f,
        animationSpec = tween(durationMillis = RedtvTokens.MotionMs, easing = FastOutSlowInEasing),
        label = "episodeButtonScale"
    )
    val shape = RoundedCornerShape(RedtvTokens.RadiusCard)
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(epScale)
            .clickable(onClick = onClick),
        shape = shape,
        color = when {
            focused -> MaterialTheme.colorScheme.primary
            isCurrent -> MaterialTheme.colorScheme.surfaceVariant
            else -> MaterialTheme.colorScheme.surface
        },
        border = when {
            focused -> BorderStroke(RedtvTokens.FocusRingWidth, MaterialTheme.colorScheme.secondary)
            isCurrent -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else -> null
        }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp)
        ) {
            Text(
                text = ep.episodeName?.takeIf { it.isNotBlank() && it.length <= 6 }
                    ?: stringResource(R.string.detail_episode_n, ep.episodeIndex),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (focused || isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = if (focused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isCurrent) {
                Text(
                    text = stringResource(R.string.detail_watched_here),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(DetailEpisodeFocus.watchedMarkArgb()),
                    maxLines = 1
                )
            }
        }
    }
}
