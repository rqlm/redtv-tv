package com.redtv.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.ui.theme.RedDeep

/** 海报卡聚焦视觉的颜色决策（ARGB）：抽出来是为了让"白框 + 白底黑字"能在 JVM 里离线钉住 */
internal object VideoCardStyle {
    private const val WHITE = 0xFFFFFFFFL
    private const val BLACK = 0xFF000000L
    private const val TRANSPARENT = 0x00000000L

    /** 聚焦描边色；null 表示未聚焦，调用方必须整条不画（`border(0.dp)` 是发丝线不是无边框） */
    fun borderArgb(highlighted: Boolean): Long? = if (highlighted) WHITE else null

    fun titleBackgroundArgb(highlighted: Boolean): Long = if (highlighted) WHITE else TRANSPARENT

    fun titleTextArgb(highlighted: Boolean, normalTextArgb: Long): Long = if (highlighted) BLACK else normalTextArgb
}

/** 海报卡片：遥控器聚焦时放大 + 白色整卡描边，标题变白底黑字条（用户 2026-10-31 选定）。
 *  [forceFocused] 让卡片在焦点树没落上来时也按聚焦态画（首页冷启动抢焦失败的兜底，见 HomeScreen） */
@Composable
fun VideoCard(
    video: VideoBriefDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    forceFocused: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused || forceFocused
    val borderArgb = VideoCardStyle.borderArgb(highlighted)
    val onSurfaceArgb = MaterialTheme.colorScheme.onSurface.toArgb()
    Column(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(if (highlighted) 1.06f else 1.0f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            // 聚焦框包住海报和标题整卡；未聚焦时整条不挂，绝不能写 border(0.dp)（那是恒 1px 发丝线）
            .then(
                if (borderArgb != null) Modifier.border(3.dp, Color(borderArgb), RoundedCornerShape(10.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            AsyncImage(
                model = video.coverUrl,
                contentDescription = video.title,
                // Fit 而非 Crop：海报完整显示不被裁头去尾，比例不合时露出卡片底色
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            if (badge != null) {
                CornerChip(text = badge, alignment = Alignment.TopStart, background = Color(0xCC000000))
            }
            if (video.episodeCount > 0) {
                CornerChip(
                    text = "${video.episodeCount}集",
                    alignment = Alignment.BottomEnd,
                    background = RedDeep.copy(alpha = 0.7f)
                )
            }
        }
        Text(
            text = video.title,
            style = MaterialTheme.typography.titleMedium,
            color = Color(VideoCardStyle.titleTextArgb(highlighted, onSurfaceArgb.toLong())),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 8.dp)
                .then(
                    // 聚焦时标题从"卡下方的普通文字"变成贴底的白底黑字条（参考 App 的观感）
                    if (highlighted) Modifier
                        .fillMaxWidth()
                        .background(
                            Color(VideoCardStyle.titleBackgroundArgb(true)),
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                    else Modifier
                )
        )
    }
}

/** 海报角标：左上/右下之类别名文字小胶囊，内容自适应宽度 */
@Composable
private fun BoxScope.CornerChip(text: String, alignment: Alignment, background: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        maxLines = 1,
        modifier = Modifier
            .align(alignment)
            .padding(4.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

/** 板块标题：左侧主色竖条 + 标题，首页与设置页共用同一套视觉 */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(6.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.primary)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

/** 首页一个板块：标题 + 横向卡片列表。title=null 时不渲染标题行（设置页自己已有板块标题）
 *  [hScrollState] 由调用方持有：首页整页 Lazy 化后这一行滚出视口会被卸载，内部 remember 复位，
 *  横向走到第 3 屏再回顶就回到第 1 屏。传 null 时按今天的本地状态走（设置页等调用点行为不变）
 *  [firstCardModifier] 只挂在这一栏第一张卡上：首页要靠它把上一条【下】的落点要到手
 *  [modifier] 挂在整块（含标题）外面：首页用它接管这一栏的【下】 */
@Composable
fun SectionRow(
    title: String?,
    videos: List<VideoBriefDto>,
    onVideoClick: (VideoBriefDto) -> Unit,
    modifier: Modifier = Modifier,
    cardModifier: (VideoBriefDto) -> Modifier = { Modifier },
    firstCardModifier: Modifier = Modifier,
    hScrollState: ScrollState? = null
) {
    if (videos.isEmpty()) return
    val localScrollState = rememberScrollState()
    Column(modifier = modifier.fillMaxWidth()) {
        title?.let { SectionTitle(it) }
        // 手动 Row+全量组合：LazyRow 屏外卡片不组合，焦点恢复 requestFocus 会抛异常；Row 配 horizontalScroll 可 bringIntoView
        Row(
            modifier = Modifier
                .horizontalScroll(hScrollState ?: localScrollState)
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            videos.forEachIndexed { index, video ->
                // 横向列表中卡片宽度不受约束，给固定宽让海报宽高比生效
                VideoCard(
                    video = video,
                    onClick = { onVideoClick(video) },
                    modifier = Modifier
                        .width(180.dp)
                        .then(if (index == 0) firstCardModifier else Modifier)
                        .then(cardModifier(video))
                )
            }
        }
    }
}

/**
 * 二级页页头：最左边一颗看得见的「‹ 返回」，右边跟页面标题。
 *
 * 遥控器的 BACK 键一直能用，但老人不知道——屏上没有出口，走出去就只能靠猜。
 * 播放器不加页头：它有自己的控制条和两段式返回。
 */
@Composable
fun ScreenHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.displaySmall
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 24.dp, top = 24.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BackButton(onBack = onBack)
        Text(
            text = title,
            style = titleStyle,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp)
        )
    }
}

/**
 * 返回按钮本体。标题写在别处的页面（详情页的标题在海报旁边）单独摆一颗就够了。
 *
 * 不做放大动画：页头一放大就把标题行顶歪，这里的焦点语言用金色描边。
 */
@Composable
fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .clickable(onClick = onBack),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (focused) {
            BorderStroke(3.dp, MaterialTheme.colorScheme.secondary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f))
        }
    ) {
        Text(
            text = "‹ 返回",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
        )
    }
}

@Composable
fun ErrorHint(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(message, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error)
        Spacer8()
        BigButton(text = "重新加载", onClick = onRetry)
    }
}

/**
 * 下架提示：只说明去向，不摆"重新加载"。
 * 墓碑是永久的，一个按下去永远不会成功的按钮对老人来说就是"App 坏了"。
 */
@Composable
fun GoneHint(title: String?) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = ErrorClassifier.goneNotice(title, "，正在返回首页"),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(if (focused) 1.05f else 1.0f)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primary,
        // 与首页卡片同一套焦点语言：仅靠 1.05 缩放电视上根本看不出来
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.secondary) else null
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.padding(horizontal = 36.dp, vertical = 14.dp)
        )
    }
}

@Composable
private fun Spacer8() = Box(modifier = Modifier.height(16.dp))
