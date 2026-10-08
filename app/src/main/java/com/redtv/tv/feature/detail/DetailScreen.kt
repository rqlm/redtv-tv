package com.redtv.tv.feature.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.redtv.tv.core.data.EpisodeDto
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
    viewModel: DetailViewModel = viewModel(key = "detail-$videoId", factory = DetailViewModel.factory(videoId))
) {
    val state by viewModel.uiState.collectAsState()
    // 进入详情页焦点自动落主操作按钮（TV端惯例，老人拿到遥控器即可直接按确定）
    val playFocus = remember { FocusRequester() }
    var playHasFocus by remember { mutableStateOf(false) }
    val playFocusModifier = Modifier
        .focusRequester(playFocus)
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
                // 进度按 (设备, 影片) 只存一条，续播点得同时供大按钮和选集格子用：
                // 只给大按钮用的话，点被标成"看至此集"的那一格会从头播，标记反而骗了用户
                val resumeEp = detail.resumeEpisodeIndex?.takeIf { target ->
                    line?.episodes?.any { it.episodeIndex == target } == true
                }
                val resumeSec = detail.resumePositionSec ?: 0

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
                        AsyncImage(
                            model = detail.coverUrl,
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
                                BigButton(
                                    modifier = playFocusModifier,
                                    text = if (resumeEp != null) "继续播放 第${resumeEp}集" else "开始播放",
                                    onClick = {
                                        if (resumeEp != null) {
                                            onPlay(resumeEp, resumeSec, line.lineKey)
                                        } else {
                                            onPlay(line.episodes.first().episodeIndex, 0, line.lineKey)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    if (detail.lines.size > 1) {
                        Text(
                            text = "播放线路（自动选择最流畅的）",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(top = 28.dp, bottom = 8.dp)
                        )
                        // LazyRow 横向焦点搜索在 TV 遥控器下失效，改手动 Row+滚动
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            detail.lines.forEachIndexed { index, l ->
                                LineChip(
                                    text = l.lineName,
                                    selected = index == state.selectedLineIndex,
                                    onClick = { viewModel.onLineSelected(index) }
                                )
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
                            onClick = {
                                onPlay(
                                    it.episodeIndex,
                                    if (it.episodeIndex == resumeEp) resumeSec else 0,
                                    line.lineKey
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LineChip(text: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(if (focused) 1.06f else 1.0f),
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        // 焦点用金色描边+放大，与"选中"的红色填充各自独立，两者同时成立时也看得清
        border = when {
            focused -> BorderStroke(3.dp, MaterialTheme.colorScheme.secondary)
            selected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else -> BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f))
        },
        onClick = onClick
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
        )
    }
}

/** 选集 6 列网格（对齐主流TV端），正在看的集打金色标记 */
@Composable
private fun EpisodeGrid(episodes: List<EpisodeDto>, currentEpisode: Int?, onClick: (EpisodeDto) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        episodes.chunked(6).forEach { rowEps ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowEps.forEach { ep ->
                    Box(modifier = Modifier.weight(1f)) {
                        EpisodeButton(
                            ep = ep,
                            isCurrent = ep.episodeIndex == currentEpisode,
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
private fun EpisodeButton(ep: EpisodeDto, isCurrent: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(if (focused) 1.06f else 1.0f)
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
                    text = "看至此集",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1
                )
            }
        }
    }
}
