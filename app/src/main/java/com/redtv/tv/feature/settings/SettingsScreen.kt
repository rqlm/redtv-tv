package com.redtv.tv.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.R
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ByteFormat
import com.redtv.tv.core.util.PlayerDiagnostics
import com.redtv.tv.core.util.RedLogger
import com.redtv.tv.ui.components.ScreenHeader
import com.redtv.tv.ui.components.SectionRow
import kotlinx.coroutines.delay

/**
 * 设置页两栏（用户口径"设置页的UI太不合理也不好看"→ 选定"两栏布局"）：
 * 左列是分组名，右列只显示选中的那一组。
 *
 * 原来五个分组从上到下堆成一列，接口地址那种长文本占掉大半屏，
 * 老人要找「清理图片缓存」得一路翻到底；现在分组名常驻左列，
 * 待查几部、几个接口不点进去也能看见。
 */
private val RailShape = RoundedCornerShape(14.dp)
private val RailWidth = 300.dp

/** 左列的五个分组。名字与原来的小节标题一字不改，老人才认得出是同一页 */
private enum class SettingTab {
    SOURCE, FINISHED, REVIEW, STORAGE, ABOUT
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onVideoClick: (Long) -> Unit,
    onAddSource: () -> Unit,
    onOpenReview: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsState()

    // 从"添加影视接口"填写页退回来时重读一遍：新保存的接口要立刻出现在列表里，
    // 否则老人会以为没加上，连着按进去再填一遍同样的地址。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.loadAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }

    var selected by rememberSaveable { mutableStateOf(SettingTab.SOURCE) }
    // 反馈写在它自己那一组里：清完缓存弹一句，人已经在存储空间了；
    // 存接口弹一句要跳回影视接口那一组才看得见，不切过去就等于反馈丢了
    LaunchedEffect(state.notice?.section) {
        state.notice?.section?.let {
            selected = if (it == SettingsNotice.Section.STORAGE) SettingTab.STORAGE else SettingTab.SOURCE
        }
    }

    // 右栏按【左】必须回到"自己这一组"那一格。几何焦点搜索会挑竖着对齐的邻居：
    // 采后复查那一行（y≈330）左边正对着「已看完」，按左就跳了组，右栏内容当场换掉，
    // 老人只会以为"我按了一下键，页面自己跑了"。
    val railFocusers = remember { SettingTab.entries.associateWith { FocusRequester() } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        ScreenHeader(
            title = "设置",
            onBack = onBack,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        // 这里绝不能用 return@Column：composable lambda 里提前返回，Compose 编译器不会补 endGroup，
        // loading 结束换成完整内容时组结构对不上，直接 IndexOutOfBoundsException 崩掉整页
        if (state.isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 24.dp, top = 32.dp)
            )
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .width(RailWidth)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SettingRailItem(
                        title = "影视接口",
                        summary = "${state.sources.size} 个",
                        selected = selected == SettingTab.SOURCE,
                        onFocus = { selected = SettingTab.SOURCE },
                        focusRequester = railFocusers.getValue(SettingTab.SOURCE)
                    )
                    SettingRailItem(
                        title = "已看完",
                        summary = if (state.finished.isEmpty()) null else "${state.finished.size} 部",
                        selected = selected == SettingTab.FINISHED,
                        onFocus = { selected = SettingTab.FINISHED },
                        focusRequester = railFocusers.getValue(SettingTab.FINISHED)
                    )
                    SettingRailItem(
                        title = "采集复查",
                        summary = if (state.reviewPending > 0) "待查 ${state.reviewPending} 部" else "无待查",
                        summaryIsAccent = state.reviewPending > 0,
                        selected = selected == SettingTab.REVIEW,
                        onFocus = { selected = SettingTab.REVIEW },
                        focusRequester = railFocusers.getValue(SettingTab.REVIEW)
                    )
                    SettingRailItem(
                        title = "存储空间",
                        summary = "图片缓存 ${ByteFormat.human(state.storage.imageCacheBytes)}",
                        selected = selected == SettingTab.STORAGE,
                        onFocus = { selected = SettingTab.STORAGE },
                        focusRequester = railFocusers.getValue(SettingTab.STORAGE)
                    )
                    SettingRailItem(
                        title = "关于",
                        summary = readVersionName(),
                        selected = selected == SettingTab.ABOUT,
                        onFocus = { selected = SettingTab.ABOUT },
                        focusRequester = railFocusers.getValue(SettingTab.ABOUT)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // 【左】交还给左列当前选中的那一格，不让几何搜索挑到隔壁组
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                                runCatching { railFocusers.getValue(selected).requestFocus() }
                                true
                            } else {
                                false
                            }
                        }
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 48.dp)
                ) {
                    when (selected) {
                        SettingTab.SOURCE -> SourceSitesPanel(
                            sources = state.sources,
                            onAddSource = onAddSource,
                            notice = state.notice?.text.takeIf {
                                state.notice?.section == SettingsNotice.Section.SOURCE
                            }
                        )

                        SettingTab.FINISHED -> FinishedPanel(
                            finished = state.finished,
                            onVideoClick = onVideoClick
                        )

                        SettingTab.REVIEW -> ReviewPanel(
                            pending = state.reviewPending,
                            onOpenReview = onOpenReview
                        )

                        SettingTab.STORAGE -> StoragePanel(
                            imageCacheBytes = state.storage.imageCacheBytes,
                            libraryBytes = state.storage.libraryBytes,
                            onClearCache = viewModel::clearImageCache,
                            notice = state.notice?.text.takeIf {
                                state.notice?.section == SettingsNotice.Section.STORAGE
                            }
                        )

                        SettingTab.ABOUT -> AboutPanel()
                    }
                }
            }
        }
    }
}

/**
 * 左列的一格。焦点落到就等于选中——遥控器上下移动即切分组，
 * 再让老人按一次确定才换内容，等于在白按一次键。
 *
 * onFocusChanged 必须挂在 focusable 之前：挂后面焦点进得去却画不出自己的框。
 */
@Composable
private fun SettingRailItem(
    title: String,
    summary: String?,
    selected: Boolean,
    onFocus: () -> Unit,
    focusRequester: FocusRequester,
    summaryIsAccent: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                    selected -> MaterialTheme.colorScheme.surface
                    else -> Color.Transparent
                },
                RailShape
            )
            .then(
                if (focused) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.secondary, RailShape)
                } else {
                    // 未聚焦不能写成 border(0.dp, ...)：0 宽度是发丝线，每格都会描出一圈金边
                    Modifier
                }
            )
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.hasFocus
                if (it.hasFocus) onFocus()
            }
            // 确定键＝进这一组的内容：焦点已经落在这一格上，再按确定什么也不发生，
            // 老人只会以为这一组是空的。走和【右】完全同一条几何搜索，不另立落点
            .clickable { focusManager.moveFocus(FocusDirection.Right) }
            .padding(start = 22.dp, end = 18.dp, top = 16.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        if (selected || focused) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            Color.Transparent
                        }
                    )
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected || focused) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        if (summary != null) {
            Text(
                text = summary,
                fontSize = 15.sp,
                color = when {
                    summaryIsAccent -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 17.dp, top = 6.dp)
            )
        }
    }
}

@Composable
private fun SourceSitesPanel(
    sources: List<SourceSiteDto>,
    onAddSource: () -> Unit,
    notice: String?
) {
    SettingHeader("影视接口")
    SettingHint("当前已接入 ${sources.size} 个接口。新添加的接口只保存，不会立刻采集，等下一轮播放稳定期的自动采集生效。")

    if (sources.isNotEmpty()) {
        SettingGroup {
            sources.forEachIndexed { index, site ->
                if (index > 0) SettingDivider()
                // 纯展示行：地址是给人核对的，不是给人点的，别让它抢走遥控器的落点
                SettingTextRow(title = site.name, detail = site.apiUrl)
            }
        }
    }

    SettingGroup {
        SettingRow(title = "添加影视接口", showChevron = true, onClick = onAddSource)
    }

    NoticeLine(notice)
}

@Composable
private fun FinishedPanel(finished: List<ProgressItemDto>, onVideoClick: (Long) -> Unit) {
    SettingHeader("已看完")
    if (finished.isEmpty()) {
        SettingHint("看到最后一集、且这一集看过 85% 的剧会出现在这里，首页那一栏就不再显示它们。")
    } else {
        // 复用首页的卡片行：看完的剧从首页挪到这里，长得一样老人才认得出是同一部。
        // 面板不套 SectionRow——它内层自带 24dp 内缩进，套进面板就成了 24+24 的双重缩进。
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
            onVideoClick = { onVideoClick(it.id) },
            modifier = Modifier.padding(top = 6.dp)
        )
        SettingHint("这些剧已经看完了。想再看一遍，从这里进去就行。")
    }
}

@Composable
private fun ReviewPanel(pending: Int, onOpenReview: () -> Unit) {
    SettingHeader("采集复查")
    SettingGroup {
        SettingRow(
            title = "采后复查",
            value = if (pending > 0) "待查 $pending 部" else "无待查",
            valueIsAccent = pending > 0,
            showChevron = true,
            onClick = onOpenReview
        )
    }
    SettingHint("接口自己采回来的新片子进这里，逐条看过再决定留不留；退掉的片子不会再被采回来。")
}

@Composable
private fun StoragePanel(
    imageCacheBytes: Long,
    libraryBytes: Long,
    onClearCache: () -> Unit,
    notice: String?
) {
    SettingHeader("存储空间")
    SettingGroup {
        SettingRow(
            title = "海报图片缓存",
            value = ByteFormat.human(imageCacheBytes),
            valueIsAccent = true
        )
        SettingDivider()
        SettingRow(
            title = "片库数据（不可清理）",
            value = ByteFormat.human(libraryBytes),
            valueIsAccent = true
        )
    }
    // 动作单独一张卡：和"不可清理"挤在同一块面板里，看着像清理会连片库一起清掉
    SettingGroup {
        SettingActionRow(text = "清理图片缓存", onClick = onClearCache)
    }
    SettingHint("清理只删除已下载的海报图片，影视列表和观看进度都不受影响；下次浏览会重新加载海报。")
    NoticeLine(notice)
}

@Composable
private fun AboutPanel() {
    SettingHeader("关于")
    val context = LocalContext.current
    val versionName = readVersionName()
    val recentLogs = RedLogger.snapshotText(12)
    val stabilitySummary = PlayerDiagnostics.summarizeRecent(12)

    SettingGroup {
        SettingRow(title = "应用名称", value = stringResource(R.string.app_name))
        SettingDivider()
        SettingRow(title = "版本", value = versionName)
    }

    SettingGroup {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "播放器稳定性摘要",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stabilitySummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 8
            )
        }
    }

    SettingGroup {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "诊断快照（最近 12 条）",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = recentLogs.ifBlank { "暂无诊断日志" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 12
            )
        }
    }

    SettingGroup {
        SettingActionRow(text = "复制诊断快照", onClick = {
            val payload = buildString {
                appendLine("版本: $versionName")
                appendLine("播放器稳定性摘要:")
                appendLine(stabilitySummary)
                appendLine()
                appendLine("诊断日志:")
                append(recentLogs.ifBlank { "暂无诊断日志" })
            }
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("redtv_diagnostics", payload))
            Toast.makeText(context, "诊断快照已复制", Toast.LENGTH_SHORT).show()
        })
    }

    // 遥控器用户只能靠焦点滚动：这块没有可点行，不给它焦点落点的话，
    // 右栏滚到说明文字那一段就再也动不了。
    SettingGroup(focusable = true) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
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
        }
    }
    SettingHint("左列按【上/下】换分组，按【右】或【确定】进到这一组的内容里，按【左】回到左列。")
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
