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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.di.rememberAppContainer
import kotlin.math.roundToInt
import com.redtv.tv.ui.components.BackButton
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.ErrorHint
import com.redtv.tv.ui.components.GoneHint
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
                message = state.errorMessage ?: "加载失败",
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

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 48.dp, vertical = 24.dp)
                ) {
                    // 返回放最上面单独一行：这一页的标题在海报右侧同行，塞不进那一行；
                    // 也不给它抢焦点——下面的 playFocus 协程会把焦点要回「开始播放」
                    BackButton(onBack = onBack, modifier = Modifier.padding(bottom = 16.dp))
                    Row {
                        // 蓝图 S3：海报框是固定 210×300dp，直接换算成 px 在 ImageRequest 上声明 size()
                        //（异步解码只取这一尺寸，不再对原图全量解码→内存下降；渲染尺寸不变故 UI 不变）。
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
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                        Column(
                            modifier = Modifier
                                .padding(start = 32.dp)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = detail.title,
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOfNotNull(detail.year, detail.area, detail.category)
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = detail.description?.takeIf { it.isNotBlank() }
                                    ?: "这部红色经典值得一看。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (line != null && line.episodes.isNotEmpty()) {
                                // 用户 2026-10-31 需求④：线路不再逐条列出来手动切，只在大按钮同一行
                                // 靠最右报一个条数。自动选优与播放失败自动换线都在选线层，这里只交代有几条
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BigButton(
                                        modifier = playFocusModifier,
                                        text = if (resumeEp != null) "继续播放 第${resumeEp}集" else "开始播放",
                                        // 需求#3：测速没跑完时按钮照点，点了排在门后面，测完才进播放器。
                                        // 集数/秒数/线路都在放行那一刻由 ViewModel 现取，不拿这里的快照
                                        onClick = {
                                            viewModel.requestPlay { target ->
                                                onPlay(target.episodeIndex, target.resumeSec, target.lineKey)
                                            }
                                        }
                                    )
                                    // 计数靠最右：它是"这部还有几条源"的说明，不是第二个操作。
                                    // 测速还在跑时这一格改报等待态，用户才知道按下去为什么要等一下
                                    val lineHint = if (state.waitingForSpeedTest) "正在测速选路…"
                                    else DetailLineCount.label(detail.lines.size)
                                    lineHint?.let {
                                        Text(
                                            text = it,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = "选集",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
                    )
                    if (line == null || line.episodes.isEmpty()) {
                        Text(
                            text = "暂时没有可用剧集，换个线路试试",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        EpisodeGrid(
                            episodes = line.episodes,
                            currentEpisode = detail.resumeEpisodeIndex,
                            downFocus = epDownFocus,
                            onClick = {
                                // 先落标记再进播放器：「看到此集」跟着用户的点选即时走，
                                // 不等播放器写进度、也不等返回时 ON_RESUME 补读（需求⑤）
                                viewModel.onEpisodeClicked(it.episodeIndex)
                                // 测速未完时同样先排着（需求#3）：点的是哪一集记着，放行时按那一集进
                                viewModel.requestPlay(it.episodeIndex) { target ->
                                    onPlay(target.episodeIndex, target.resumeSec, target.lineKey)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/** 选集 6 列网格（对齐主流TV端），正在看的集打黄字「看到此集」；[downFocus] 挂在当前集那一格上，
 *  让「开始播放」的【下】落点跟随选择（需求 二.2），下标由 [DetailEpisodeFocus.downTargetIndex] 现算 */
@Composable
private fun EpisodeGrid(
    episodes: List<EpisodeDto>,
    currentEpisode: Int?,
    downFocus: FocusRequester,
    onClick: (EpisodeDto) -> Unit
) {
    val target = DetailEpisodeFocus.downTargetIndex(episodes, currentEpisode)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
    // 项3：选集格聚焦放大改 220ms 缓动，消除瞬时跳变
    val epScale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1.0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "episodeButtonScale"
    )
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(epScale)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = when {
            focused -> MaterialTheme.colorScheme.primary
            isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            else -> MaterialTheme.colorScheme.surface
        },
        border = if (isCurrent) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp)
        ) {
            Text(
                text = ep.episodeName?.takeIf { it.isNotBlank() && it.length <= 6 } ?: "第${ep.episodeIndex}集",
                style = MaterialTheme.typography.labelLarge,
                color = if (focused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isCurrent) {
                Text(
                    text = "看到此集",
                    style = MaterialTheme.typography.labelSmall,
                    // 需求 二.2：观看记录标记用黄字，金/次色在深色底上偏橙，不够醒目
                    color = Color(DetailEpisodeFocus.watchedMarkArgb()),
                    maxLines = 1
                )
            }
        }
    }
}
