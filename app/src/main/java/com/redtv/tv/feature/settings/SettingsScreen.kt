package com.redtv.tv.feature.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.R
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ByteFormat
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.SectionRow
import com.redtv.tv.ui.components.SectionTitle
import kotlinx.coroutines.delay

/** 与首页提示条同一节奏：老人不该为了关掉一条反馈去按遥控器 */
private const val NOTICE_AUTO_DISMISS_MS = 10_000L

@Composable
fun SettingsScreen(
    onVideoClick: (Long) -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }

    // 横向缩进交给各板块自己的 24dp（与首页同一套），外层只留底部留白，否则卡片行会被缩进两次
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 48.dp)
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(start = 24.dp, top = 24.dp)
        )

        // 这里绝不能用 return@Column：composable lambda 里提前返回，Compose 编译器不会补 endGroup，
        // loading 结束换成完整内容时组结构对不上，直接 IndexOutOfBoundsException 崩掉整页
        if (state.isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 24.dp, top = 32.dp)
            )
        } else {
            SourceSitesSection(
                sources = state.sources,
                name = state.sourceName,
                url = state.sourceUrl,
                onNameChange = viewModel::onSourceNameChange,
                onUrlChange = viewModel::onSourceUrlChange,
                onAdd = viewModel::addSource,
                notice = state.notice?.text.takeIf {
                    state.notice?.section == SettingsNotice.Section.SOURCE
                }
            )

            FinishedSection(finished = state.finished, onVideoClick = onVideoClick)

            StorageSection(
                imageCacheBytes = state.storage.imageCacheBytes,
                libraryBytes = state.storage.libraryBytes,
                onClearCache = viewModel::clearImageCache,
                notice = state.notice?.text.takeIf {
                    state.notice?.section == SettingsNotice.Section.STORAGE
                }
            )

            AboutSection()
        }
    }
}

@Composable
private fun SourceSitesSection(
    sources: List<SourceSiteDto>,
    name: String,
    url: String,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onAdd: () -> Unit,
    notice: String?
) {
    SectionTitle("影视接口")
    SectionHint(
        "当前已接入 ${sources.size} 个接口。新添加的接口只保存，不会立刻采集，" +
            "等下一轮播放稳定期的自动采集生效。"
    )
    sources.forEach { site ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = site.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.width(180.dp)
            )
            Text(
                text = site.apiUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }

    val dpadEscape = dpadEscapeModifier()
    SectionHint(
        text = "想打字就按【确定】调出键盘，打完按【返回】收起；按【上/下】可以直接离开这一格。",
        modifier = Modifier.padding(top = 14.dp)
    )
    TextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text("接口名称") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp)
            .then(dpadEscape)
    )
    TextField(
        value = url,
        onValueChange = onUrlChange,
        label = { Text("接口地址（http:// 开头）") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 12.dp)
            .then(dpadEscape)
    )
    BigButton(
        text = "添加接口",
        onClick = onAdd,
        modifier = Modifier.padding(start = 24.dp, top = 16.dp)
    )
    NoticeLine(notice)
}

/**
 * 遥控器进这两格输入框要能出得去，也要能按得到：
 * - 上下键会被单行输入框当成光标移动吃掉，按进来就出不去，下面的板块全成了死角，直接交还焦点系统；
 * - 光标一落上去系统就自动弹软键盘，把「添加接口 / 已看完 / 存储空间 / 关于」整片盖住，
 *   老人根本不知道自己是被键盘挡住的。所以聚焦只隐藏键盘，要输入得自己按【确定】把它叫出来。
 */
@Composable
private fun dpadEscapeModifier(): Modifier {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return Modifier
        .onFocusChanged { if (it.hasFocus) keyboard?.hide() }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionDown -> {
                    focusManager.moveFocus(FocusDirection.Down)
                    true
                }
                Key.DirectionUp -> {
                    focusManager.moveFocus(FocusDirection.Up)
                    true
                }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                    keyboard?.show()
                    true
                }
                else -> false
            }
        }
}

/**
 * 反馈贴在触发它的那个按钮下面：沉到页尾等于让老人为了看一句结果再翻半页。
 *
 * 按钮正好压在屏幕下沿时，它下面这一行会落在屏幕外，所以出现后还要把自己滚进可视区，
 * 否则"贴旁边"和"沉页尾"是同一个毛病。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoticeLine(text: String?) {
    if (text == null) return
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requester) { requester.bringIntoView() }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier
            .bringIntoViewRequester(requester)
            .padding(start = 24.dp, end = 24.dp, top = 16.dp)
    )
}

@Composable
private fun FinishedSection(finished: List<ProgressItemDto>, onVideoClick: (Long) -> Unit) {
    SectionTitle("已看完")
    // 同上：SectionTitle 已经开了一组，这里再 return 会让组结构错位
    if (finished.isEmpty()) {
        SectionHint("看到最后一集、且这一集看过 85% 的剧会出现在这里，首页那一栏就不再显示它们。")
    } else {
        // 复用首页的卡片行：看完的剧从首页挪到这里，长得一样老人才认得出是同一部
        SectionRow(
            title = null,
            videos = finished.map {
                VideoBriefDto(
                    id = it.videoId,
                    title = it.title,
                    coverUrl = it.coverUrl,
                    category = it.category
                )
            },
            onVideoClick = { onVideoClick(it.id) }
        )
    }
}

@Composable
private fun StorageSection(
    imageCacheBytes: Long,
    libraryBytes: Long,
    onClearCache: () -> Unit,
    notice: String?
) {
    SectionTitle("存储空间")
    StorageRow(label = "海报图片缓存", value = ByteFormat.human(imageCacheBytes))
    StorageRow(label = "片库数据（不可清理）", value = ByteFormat.human(libraryBytes))
    SectionHint(
        text = "清理只删除已下载的海报图片，影视列表和观看进度都不受影响；下次浏览会重新加载海报。",
        modifier = Modifier.padding(top = 8.dp)
    )
    BigButton(
        text = "清理图片缓存",
        onClick = onClearCache,
        modifier = Modifier.padding(start = 24.dp, top = 16.dp)
    )
    NoticeLine(notice)
}

@Composable
private fun StorageRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.width(320.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
private fun AboutSection() {
    SectionTitle("关于")
    // 遥控器用户只能靠焦点滚动：这一格不可聚焦的话，焦点到「清理图片缓存」就到底了，
    // 关于板块永远只能看见标题看不见内容，所以给它一个可聚焦的落点。
    var focused by remember { mutableStateOf(false) }
    val cardShape = RoundedCornerShape(12.dp)
    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp)
            .onFocusChanged { focused = it.hasFocus }
            .focusable()
            .border(if (focused) 3.dp else 0.dp, MaterialTheme.colorScheme.secondary, cardShape)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.secondary
            )
            Text(
                text = "一款放在家里的红色影视电视应用：只收抗战、谍战、革命历史这类电视剧，" +
                    "片库存在本机，不注册、不登录、不收费。",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "遥控器操作：方向键移动焦点，确定键进入，返回键退回上一页。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "版本 ${readVersionName()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

/** 板块下的说明文字：弱一级颜色，别和可操作项抢焦点 */
@Composable
private fun SectionHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 24.dp, end = 24.dp)
    )
}

/**
 * 版本号取包自带的 versionName，不在界面里写死：每次打版都要改 versionName，
 * 界面里再抄一份必然对不上，老人看到的就成了假版本。
 */
@Composable
private fun readVersionName(): String {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "未知"
    }
}
