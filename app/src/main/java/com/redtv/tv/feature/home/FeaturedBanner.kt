package com.redtv.tv.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.components.tvGlass
import com.redtv.tv.ui.theme.posterRequest
import kotlin.math.roundToInt

internal fun bannerPosition(offset: Int, width: Int, count: Int): Float {
    if (width <= 0 || count < 2) return 0f
    return (offset.toFloat() / width).coerceIn(0f, (count - 1).toFloat())
}

/** Compact featured rail: complete portrait art, clear title and metadata, and an explicit detail action. */
@Composable
internal fun FeaturedBanner(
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
    val currentPage by remember(hScroll, videos.size) {
        derivedStateOf {
            bannerPosition(hScroll.value, widthPx, videos.size).roundToInt()
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(224.dp)
                .then(bannerFocusMod)
                .clip(RoundedCornerShape(16.dp))
                .onFocusChanged { onFocusChange(it.hasFocus) }
        ) {
            val pageWidth = maxWidth
            val bannerHeight = maxHeight
            SideEffect {
                val px = density.run { pageWidth.roundToPx() }
                if (px != widthPx) {
                    widthPx = px
                    onPageWidth(px)
                }
            }
            Row(modifier = Modifier.horizontalScroll(hScroll)) {
                videos.forEachIndexed { index, video ->
                    Box(
                        modifier = Modifier
                            .width(pageWidth)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                            .clickable { onVideoClick(video.id) }
                    ) {
                        val posterWidth = minOf(bannerHeight * 0.68f, pageWidth * 0.30f)
                        Row(
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (pageWidth < 540.dp) 12.dp else 32.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = posterRequest(video.coverUrl),
                                contentDescription = video.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .width(posterWidth)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Column(
                                modifier = Modifier.weight(1f).padding(end = if (pageWidth < 540.dp) 0.dp else 24.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = video.title,
                                    style = if (pageWidth < 540.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOfNotNull(
                                        video.year,
                                        video.category,
                                        video.episodeCount.takeIf { it > 0 }?.let { "${it}集" }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "按【确定】查看详情",
                                    style = if (pageWidth < 540.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.titleMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.testTag("featured-entry-hint")
                                        .tvGlass(primary = true)
                                        .padding(horizontal = 22.dp, vertical = 9.dp)
                                )
                            }
                        }
                        if (focused && index == currentPage) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .border(3.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(16.dp))
                                    .clearAndSetSemantics { testTag = "featured-focus-ring" }
                            )
                        }
                    }
                }
            }
        }
        if (videos.size > 1) {
            val active = MaterialTheme.colorScheme.primary
            val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
            // 宽度总和固定。只在绘制阶段读取实时滚动量，手指停在哪一帧，指示器就停在哪里。
            Canvas(Modifier.fillMaxWidth().padding(top = 12.dp).height(8.dp)) {
                val page = bannerPosition(hScroll.value, widthPx, videos.size)
                val unit = minOf(size.height, size.width / (2 * videos.size + 2))
                var x = center.x - unit * (videos.size + 1)
                repeat(videos.size) { index ->
                    val match = (1f - kotlin.math.abs(page - index)).coerceAtLeast(0f)
                    val width = unit * (1f + 2f * match)
                    drawRoundRect(
                        color = lerp(idle, active, match),
                        topLeft = Offset(x + unit / 2, center.y - unit / 2),
                        size = Size(width, unit), cornerRadius = CornerRadius(unit / 2)
                    )
                    x += width + unit
                }
            }
        }
    }
}
