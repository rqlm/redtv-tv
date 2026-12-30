package com.redtv.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.redtv.tv.R
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.ui.theme.LocalMotionEnabled
import com.redtv.tv.ui.theme.RedtvTokens
import com.redtv.tv.ui.theme.reveal

/**
 * 海报卡聚焦视觉的决策（2026-12-18 UI/UX 重做「放映厅 · 红幕鎏金」口径，取代 11-01 的白底标题条）：
 * 焦点 = 鎏金 3dp 焦点环 + 1.05 缩放 + 标题提亮加粗；标题底两态皆透明，海报保持完整。
 * 抽成纯函数是为了让这几条能在 JVM 里离线钉住（VideoCardStyleTest）。
 */
internal object VideoCardStyle {
    fun focusBorder(highlighted: Boolean, gold: Color): Color? = gold.takeIf { highlighted }

    fun titleColor(highlighted: Boolean, onSurface: Color): Color = if (highlighted && onSurface == RedtvTokens.Ivory) Color.White else onSurface

    /** 标题轮播开关：只有聚焦时滚（未聚焦把超出海报框的那截藏起来） */
    fun titleScrolls(highlighted: Boolean): Boolean = highlighted

    /** 「当前焦点」小胶囊：只在聚焦态显示——焦点不靠颜色单一通道表达（accessibility.md › Vision） */
    fun focusLabel(highlighted: Boolean, label: String): String? =
        label.takeIf { highlighted && it.isNotBlank() }
}

/**
 * 海报卡片：海报优先、无外框；聚焦时鎏金环 + 缩放 + 标题提亮，超长标题聚焦才轮播。
 * [forceFocused] 让卡片在焦点树没落上来时也按聚焦态画（首页冷启动抢焦失败的兜底，见 HomeScreen）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(
    video: VideoBriefDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    forceFocused: Boolean = false,
    title: String = video.title
) {
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused || forceFocused
    val gold = RedtvTokens.Gold
    val titleScrolls = VideoCardStyle.titleScrolls(highlighted) && LocalMotionEnabled.current
    val posterShape = RoundedCornerShape(RedtvTokens.RadiusCard)
    Column(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .tvFocusScale(highlighted)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .shadow(
                    elevation = if (highlighted) 16.dp else 4.dp,
                    shape = posterShape,
                    clip = false,
                    ambientColor = if (highlighted) gold else Color.Black,
                    spotColor = if (highlighted) gold else Color.Black
                )
                .clip(posterShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            // AsyncImage 由实际布局约束取得像素尺寸，避免高密度屏幕混算 dp 和 px。
            AsyncImage(
                model = video.coverUrl,
                contentDescription = title,
                // Fit 而非 Crop：海报完整显示不被裁头去尾，比例不合时露出卡片底色
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            // 鎏金焦点环（全 App 统一）：只包海报，不画整卡白框
            VideoCardStyle.focusBorder(highlighted, gold)?.let { color ->
                Box(Modifier.fillMaxSize().border(RedtvTokens.FocusRingWidth, color, posterShape))
            }
            VideoCardStyle.focusLabel(highlighted, stringResource(R.string.home_current_focus))?.let { label ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .testTag("video-card-current-focus"),
                    shape = RoundedCornerShape(8.dp),
                    color = RedtvTokens.Scrim,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = RedtvTokens.Ivory,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            // 每卡只留必要的角标：进度（左下）与集数（右下），统一深色 scrim 胶囊，不遮挡海报主体
            if (badge != null || video.episodeCount > 0) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp)) {
                    if (badge != null) CornerChip(badge, RedtvTokens.Scrim, Modifier.align(Alignment.Start))
                    if (video.episodeCount > 0) {
                        CornerChip(
                            stringResource(R.string.common_episode_count, video.episodeCount),
                            RedtvTokens.Crimson.copy(alpha = 0.92f),
                            Modifier.align(Alignment.End)
                        )
                    }
                }
            }
        }
        // 标题固定一行：超出海报框的那截，未聚焦时藏掉、聚焦时轮播；底透明、聚焦提亮
        Box(
            modifier = Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .clipToBounds()
                // 只在聚焦态挂：basicMarquee 按无限宽测量子节点再循环平移，
                // 静止态不挂这条，标题就是一行普通文字
                .then(
                    if (titleScrolls) Modifier.basicMarquee(
                        iterations = Int.MAX_VALUE,
                        animationMode = MarqueeAnimationMode.Immediately
                    ) else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
                color = VideoCardStyle.titleColor(highlighted, MaterialTheme.colorScheme.onSurface),
                maxLines = 1,
                // 轮播时不能用 Ellipsis：宽度已被 basicMarquee 放开，省略号会把正要滚出来的那截截掉
                overflow = if (titleScrolls) TextOverflow.Clip else TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 海报角标：左下/右下之类别名文字小胶囊，内容自适应宽度 */
@Composable
private fun CornerChip(text: String, background: Color, modifier: Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .padding(horizontal = 10.dp, vertical = 3.dp)
    )
}

/** 板块标题：左侧正红竖条 + 标题。水平内缩进由调用方通过 [modifier] 给（页边距统一 48dp） */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(top = 28.dp, bottom = 12.dp),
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
            modifier = Modifier.padding(start = 12.dp).reveal(title)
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
    hScrollState: ScrollState? = null,
    horizontalPadding: androidx.compose.ui.unit.Dp = RedtvTokens.PageHorizontal
) {
    if (videos.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        title?.let { SectionTitle(it, modifier = Modifier.padding(start = horizontalPadding)) }
        // 手动 Row+全量组合：LazyRow 屏外卡片不组合，焦点恢复 requestFocus 会抛异常；Row 配 horizontalScroll 可 bringIntoView
        Row(
            modifier = Modifier
                .horizontalScroll(hScrollState ?: rememberScrollState())
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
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
            .padding(start = RedtvTokens.PageHorizontal, top = 24.dp, end = RedtvTokens.PageHorizontal),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BackButton(onBack = onBack)
        Text(
            text = title,
            style = titleStyle,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp)
        )
    }
}

@Composable
fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier) =
    GlassButton(stringResource(R.string.common_back), onBack, modifier)

@Composable
fun ErrorHint(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = message,
            modifier = Modifier.reveal(message, enter = true),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        BigButton(text = stringResource(R.string.common_reload), onClick = onRetry)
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
            modifier = Modifier.reveal(title, enter = true),
            text = ErrorClassifier.goneNotice(title, "，正在返回首页"),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    GlassButton(text, onClick, modifier, primary = true)
