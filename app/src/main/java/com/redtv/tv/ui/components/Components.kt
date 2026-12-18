package com.redtv.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.redtv.tv.R
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.ui.theme.RedDeep
import kotlin.math.roundToInt

/** 海报卡聚焦视觉的决策（用户 2026-11-01 最新原话，覆盖同日早先「标题两态都要白底条」的裁定）：
 *  焦点环留主题金、白色整卡描边不要；名称背景未聚焦透明、聚焦瞬间变白；超长标题只在聚焦时轮播。
 *  抽成纯函数是为了让这几条能在 JVM 里离线钉住。 */
internal object VideoCardStyle {
    private const val WHITE = 0xFFFFFFFFL
    private const val BLACK = 0xFF000000L
    private const val TRANSPARENT = 0x00000000L

    /** 聚焦描边色；null 表示不画，调用方必须整条不挂（`border(0.dp)` 是发丝线不是无边框）。
     *  色值由调用方从 colorScheme.secondary 传进来——样式对象里不写死白，也不另起一套金。
     *  [ringEnabled]=false 时无论聚焦与否都不画环：项1 让首页三栏/详情页关掉金环、设置页保留，
     *  缩放与白底标题条仍是焦点线索（不改主题色，只按页关掉这一圈环的存在） */
    fun focusBorderArgb(highlighted: Boolean, goldArgb: Long, ringEnabled: Boolean = true): Long? =
        if (highlighted && ringEnabled) goldArgb else null

    /** 名称背景动态化：未聚焦透明、聚焦瞬间变白——白条只在聚焦态出现，明确指示当前选中项 */
    fun titleBackgroundArgb(highlighted: Boolean): Long = if (highlighted) WHITE else TRANSPARENT

    /** 字色跟着底走：白底必须黑字（深色主题的 onSurface 接近白，配白底就是白底白字）；
     *  透明底下黑字糊成一团，未聚焦走调用方传入的 onSurface */
    fun titleTextArgb(highlighted: Boolean, onSurfaceArgb: Long): Long = if (highlighted) BLACK else onSurfaceArgb

    /** 标题轮播开关：只有聚焦时滚（未聚焦把超出海报框的那截藏起来） */
    fun titleScrolls(highlighted: Boolean): Boolean = highlighted

    fun focusLabel(highlighted: Boolean, label: String): String? =
        label.takeIf { highlighted && it.isNotBlank() }
}

/** 海报卡片：遥控器聚焦时放大 + 名称条未聚焦透明、聚焦变白底黑字，超长时聚焦才轮播。
 *  [forceFocused] 让卡片在焦点树没落上来时也按聚焦态画（首页冷启动抢焦失败的兜底，见 HomeScreen）
 *  [focusRing] 是否画主题金焦点环：首页三栏/详情页传 false（项1 按页取消金环），设置页默认 true 保留 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(
    video: VideoBriefDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    forceFocused: Boolean = false,
    focusRing: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused || forceFocused
    val density = LocalDensity.current
    val borderArgb = VideoCardStyle.focusBorderArgb(highlighted, MaterialTheme.colorScheme.secondary.toArgb().toLong(), focusRing)
    val titleScrolls = VideoCardStyle.titleScrolls(highlighted)
    // 项3：焦点切换的放大从瞬时跳变改为 220ms 缓动（不改主题色，只让缩放过渡平滑）
    val cardScale by animateFloatAsState(
        targetValue = if (highlighted) 1.06f else 1.0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "videoCardScale"
    )
    Column(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(cardScale)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            // 蓝图 S3：按卡片实际渲染像素声明 size()——AsyncImage 2.4.0 没有 size 参数，
            // 改用 ImageRequest.size(px，px) 等效实现（服务端不再对 1080p 海报全量解码）。
            // BoxWithConstraints 提供 maxWidth/maxHeight：宽 = maxWidth（aspectRatio 由宽度推导），
            // 高 = min(宽/0.68，maxHeight)——与 Box 实际渲染尺寸一致（含父级高度被压缩的角落）。
            val posterWPx = (maxWidth.value * density.density).roundToInt()
            val posterHPx = minOf(
                (maxWidth.value / 0.68f).roundToInt(),
                (maxHeight.value * density.density).roundToInt()
            )
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(video.coverUrl)
                    .size(posterWPx, posterHPx)
                    .build(),
                contentDescription = video.title,
                // Fit 而非 Crop：海报完整显示不被裁头去尾，比例不合时露出卡片底色
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            VideoCardStyle.focusLabel(highlighted, stringResource(R.string.home_current_focus))?.let { label ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .testTag("video-card-current-focus"),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            if (highlighted && borderArgb != null) {
                // 焦点环回到全 App 那套主题金，只包海报；整卡白框是 10-31 被否掉的方案
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Transparent,
                    border = BorderStroke(3.dp, Color(borderArgb))
                ) {}
            }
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
        // 标题固定一行：超出海报框的那截，未聚焦时藏掉、聚焦时轮播（用户 2026-10-31 需求②）。
        // 一行的高度是硬要求——卡片不能因为标题长短在两种状态之间跳版，网格行高跟着抖
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .fillMaxWidth()
                .background(Color(VideoCardStyle.titleBackgroundArgb(highlighted)), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)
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
                text = video.title,
                style = MaterialTheme.typography.titleMedium,
                color = Color(VideoCardStyle.titleTextArgb(highlighted, MaterialTheme.colorScheme.onSurface.toArgb().toLong())),
                maxLines = 1,
                // 轮播时不能用 Ellipsis：宽度已被 basicMarquee 放开，省略号会把正要滚出来的那截截掉
                overflow = if (titleScrolls) TextOverflow.Clip else TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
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
    hScrollState: ScrollState? = null,
    focusRing: Boolean = true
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
                    focusRing = focusRing,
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
    // 项3：按钮聚焦放大改 220ms 缓动，消除瞬时跳变
    val btnScale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1.0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "bigButtonScale"
    )
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .scale(btnScale)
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
