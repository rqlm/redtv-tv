package com.redtv.tv.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.R
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ByteFormat
import com.redtv.tv.ui.components.SectionRow
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(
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

    // 横向缩进交给分组面板自己的 24dp（与首页同一套），外层只留底部留白。
    // 页面底色要显式铺：不铺的话露出的是窗口默认的中性灰，比面板的 surface 还亮一档，
    // 分组列表就成了"坑"而不是"卡片"。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
                onAddSource = onAddSource,
                notice = state.notice?.text.takeIf {
                    state.notice?.section == SettingsNotice.Section.SOURCE
                }
            )

            FinishedSection(finished = state.finished, onVideoClick = onVideoClick)

            ReviewSection(pending = state.reviewPending, onOpenReview = onOpenReview)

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
    onAddSource: () -> Unit,
    notice: String?
) {
    SettingHeader("影视接口")
    SettingHint(
        "当前已接入 ${sources.size} 个接口。新添加的接口只保存，不会立刻采集，" +
            "等下一轮播放稳定期的自动采集生效。"
    )

    if (sources.isNotEmpty()) {
        SettingGroup {
            sources.forEachIndexed { index, site ->
                if (index > 0) SettingDivider()
                // 纯展示行：地址是给人核对的，不是给人点的，别让它抢走遥控器的落点
                SettingRow(title = site.name, value = site.apiUrl)
            }
        }
    }

    SettingGroup {
        SettingRow(title = "添加影视接口", showChevron = true, onClick = onAddSource)
    }

    NoticeLine(notice)
}

@Composable
private fun FinishedSection(finished: List<ProgressItemDto>, onVideoClick: (Long) -> Unit) {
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
    }
}

@Composable
private fun ReviewSection(pending: Int, onOpenReview: () -> Unit) {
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
private fun StorageSection(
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
        SettingDivider()
        SettingActionRow(text = "清理图片缓存", onClick = onClearCache)
    }
    SettingHint("清理只删除已下载的海报图片，影视列表和观看进度都不受影响；下次浏览会重新加载海报。")
    NoticeLine(notice)
}

@Composable
private fun AboutSection() {
    SettingHeader("关于")
    SettingGroup {
        SettingRow(title = "应用名称", value = stringResource(R.string.app_name))
        SettingDivider()
        SettingRow(title = "版本", value = readVersionName())
    }
    // 遥控器用户只能靠焦点滚动：这块没有可点行，不给它焦点落点的话，
    // 焦点到「清理图片缓存」就到底了，关于的说明永远只能看见标题。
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
