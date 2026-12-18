package com.redtv.tv.feature.home

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.redtv.tv.core.data.VideoBriefDto
import kotlin.math.roundToInt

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
    val currentPage =
        if (widthPx > 0) (hScroll.value / widthPx).coerceIn(0, videos.lastIndex) else 0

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
            val posterHeightPx = (bannerHeight.value * density.density).roundToInt()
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
                        val posterWidth = bannerHeight * 0.68f
                        val posterWidthPx = with(density) { posterWidth.roundToPx() }
                        Row(
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(32.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(LocalContext.current)
                                    .data(video.coverUrl)
                                    .size(posterWidthPx, posterHeightPx)
                                    .build(),
                                contentDescription = video.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .width(posterWidth)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Column(
                                modifier = Modifier.weight(1f).padding(end = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = video.title,
                                    style = MaterialTheme.typography.headlineMedium,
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
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.testTag("featured-entry-hint")
                                ) {
                                    Text(
                                        text = "按【确定】查看详情",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                                    )
                                }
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
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                videos.forEachIndexed { index, _ ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(width = if (index == currentPage) 24.dp else 8.dp, height = 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (index == currentPage) MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.30f)
                            )
                    )
                }
            }
        }
    }
}
