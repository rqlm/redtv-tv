package com.redtv.tv.feature.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ScrollState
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.R
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.LibraryBackupGate
import com.redtv.tv.core.data.LibraryBackupGate.RestoreVerdict
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.di.rememberAppContainer
import com.redtv.tv.core.util.ByteFormat
import com.redtv.tv.core.util.PlayerDiagnostics
import com.redtv.tv.core.util.RedLogger
import com.redtv.tv.ui.components.ScreenHeader
import com.redtv.tv.ui.components.SectionRow
import com.redtv.tv.ui.theme.LoadingIndicator
import com.redtv.tv.ui.theme.Motion
import com.redtv.tv.ui.theme.reveal
import kotlin.system.exitProcess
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

/** 只恢复浏览入口，不能把用户直接送回清退、清缓存或换库操作。 */
internal enum class SettingTab(private val safe: Boolean = false) {
    FINISHED(true), SOURCE(true), REVIEW, STORAGE, BACKUP, ABOUT(true);

    fun rememberedAfter(previous: SettingTab): SettingTab = if (safe) this else previous

    companion object {
        fun resume(name: String?): SettingTab = entries.firstOrNull { it.safe && it.name == name } ?: FINISHED
    }
}

/** 反馈归谁：谁按出来的话回谁那一组，不留"默认跳影视接口"的兜底分支 */
private val SettingsNotice.Section.tab: SettingTab
    get() = when (this) {
        SettingsNotice.Section.SOURCE -> SettingTab.SOURCE
        SettingsNotice.Section.STORAGE -> SettingTab.STORAGE
        SettingsNotice.Section.BACKUP -> SettingTab.BACKUP
    }

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onVideoClick: (Long) -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(rememberAppContainer()))
) {
    val state by viewModel.uiState.collectAsState()

    // 回前台重读一遍：从详情页重看完一部退回来时，“已看完”名单可能变了；
    // 夜间自动采完回到设置页也要看到最新接口数。不把重读交给单一入口，退页时统一接住。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.loadAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("settings_navigation", Context.MODE_PRIVATE) }
    var lastSafe by remember(preferences) {
        mutableStateOf(SettingTab.resume(preferences.getString("last_safe", null)))
    }
    var selected by remember(preferences) { mutableStateOf(lastSafe) }
    var diagnostics by remember(selected) { mutableStateOf(false) }
    // 只对正在查看的结果计时。后台完成不能改分组，也不能消耗其他分组的提示。
    val visibleNotice = state.notices.values.firstOrNull { it.section.tab == selected }
    LaunchedEffect(visibleNotice) {
        if (visibleNotice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice(visibleNotice)
        }
    }
    // 扫备份要逐条开库数部数，放在 loadAll 里会拖慢整个设置页打开，焦点进这一组才扫
    LaunchedEffect(selected) {
        val safe = selected.rememberedAfter(lastSafe)
        if (safe != lastSafe) {
            lastSafe = safe
            preferences.edit().putString("last_safe", safe.name).apply()
        }
        if (selected == SettingTab.BACKUP) viewModel.loadBackup()
    }

    // API 23～28 共用一个系统对话框。是否续写由 ViewModel 保存的单次意图决定。
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> viewModel.onStoragePermissionResult(granted) }

    // 右栏按【左】必须回到"自己这一组"那一格。几何焦点搜索会挑竖着对齐的邻居：
    // 采后复查那一行（y≈330）左边正对着「已看完」，按左就跳了组，右栏内容当场换掉，
    // 老人只会以为"我按了一下键，页面自己跑了"。
    val railFocusers = remember { SettingTab.entries.associateWith { FocusRequester() } }

    // 需求#6（2026-11-01「设置页默认的焦点不是返回按钮」）：进页第一帧焦点别再停在页头那颗
    // 「返回」上——老人按【确定】的本意是"看看这一组里有什么"，结果原地退出设置页。
    // 左列那一格要等读库结束才进组合，组合前 requestFocus 会抛；冷启动时首页的抢焦协程还会再抢
    // 几次。所以照加接口页/详情页的老办法退避重试，但拿到焦点或预算用尽就永久收手：
    // 抢焦协程赖着不走的话，用户往右栏走会被一路拽回来。
    var railHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(state.isLoading) {
        if (state.isLoading) return@LaunchedEffect
        var attempt = 0
        while (!SettingsRailFocus.shouldStop(railHasFocus, attempt)) {
            delay(SettingsRailFocus.backoffMs(attempt))
            runCatching { railFocusers.getValue(selected).requestFocus() }
            attempt++
        }
    }

    // 需求#7（2026-11-01「已看完栏焦点影视的左边有影视，但按左会直接到已看完栏」）：
    // 每张卡挂自己的抢焦位、自己报自己的焦点：抢焦位给相邻那张卡声明【左】的落点用，
    // 自报的焦点只用来判断处理器该不该接管。
    // 位不从各卡自报的焦点现算、不缓存焦点对象，是因为清退/刷新后名单会变，旧 id 的 true 会作废。
    val finishedIds = state.finished.map { it.videoId }
    val finishedFocusers = remember(finishedIds) { finishedIds.associateWith { FocusRequester() } }
    val finishedFocused = remember { mutableStateMapOf<Long, Boolean>() }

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
            LoadingIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 24.dp, top = 32.dp)
            )
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .width(if (LocalConfiguration.current.screenWidthDp < 740) 180.dp else RailWidth)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SettingRailItem(
                        title = "已看完",
                        summary = state.finishedRead.summary("${state.finished.size} 部"),
                        selected = selected == SettingTab.FINISHED,
                        onFocus = { selected = SettingTab.FINISHED; railHasFocus = true },
                        focusRequester = railFocusers.getValue(SettingTab.FINISHED)
                    )
                    SettingRailItem(
                        title = "影视接口",
                        summary = state.sourceRead.summary("${state.sources.size} 个"),
                        selected = selected == SettingTab.SOURCE,
                        onFocus = { selected = SettingTab.SOURCE; railHasFocus = true },
                        focusRequester = railFocusers.getValue(SettingTab.SOURCE)
                    )
                    SettingRailItem(
                        title = "采集复查",
                        summary = state.pendingSummary,
                        summaryIsAccent = state.reviewPending > 0,
                        selected = selected == SettingTab.REVIEW,
                        onFocus = { selected = SettingTab.REVIEW; railHasFocus = true },
                        focusRequester = railFocusers.getValue(SettingTab.REVIEW)
                    )
                    SettingRailItem(
                        title = "存储空间",
                        summary = state.noticeFor(SettingsNotice.Section.STORAGE)?.text
                            ?: state.storageRead.summary("图片缓存 ${ByteFormat.human(state.storage.imageCacheBytes)}"),
                        selected = selected == SettingTab.STORAGE,
                        onFocus = { selected = SettingTab.STORAGE; railHasFocus = true },
                        focusRequester = railFocusers.getValue(SettingTab.STORAGE)
                    )
                    SettingRailItem(
                        title = "片库备份",
                        summary = when {
                            state.backup.recoveryNotice != null -> "片库重建待处置"
                            state.backup.cancelling -> "正在取消恢复"
                            state.backup.restoreWriting -> "正在登记恢复"
                            state.backup.operation == BackupOperation.RESTORE -> "正在校验备份"
                            state.backup.operation == BackupOperation.EXPORT -> "正在导出"
                            state.backup.staged -> "待重启恢复"
                            state.backup.retryRestore -> "恢复未完成，可重试"
                            state.backup.restore.notice != null -> "查看恢复结果"
                            else -> state.noticeFor(SettingsNotice.Section.BACKUP)?.text ?: "导出 / 恢复"
                        },
                        summaryIsAccent = state.backup.recoveryNotice != null || state.backup.staged,
                        selected = selected == SettingTab.BACKUP,
                        onFocus = { selected = SettingTab.BACKUP; railHasFocus = true },
                        focusRequester = railFocusers.getValue(SettingTab.BACKUP)
                    )
                    SettingRailItem(
                        title = "关于",
                        summary = when {
                            diagnostics -> "按确定收起诊断"
                            selected == SettingTab.ABOUT -> "按确定展开诊断"
                            else -> readVersionName()
                        },
                        onActivate = { diagnostics = !diagnostics },
                        selected = selected == SettingTab.ABOUT,
                        onFocus = { selected = SettingTab.ABOUT; railHasFocus = true },
                        focusRequester = railFocusers.getValue(SettingTab.ABOUT)
                    )
                }

                // 同一时间只有当前组可聚焦，快速上下切换不保留旧组或旧的滚动任务。
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .reveal(selected)
                        // 【左】只在"焦点根本不在这栏卡上"时才接管交回左列当前那一格（BUG-1 的出口：
                        // 几何搜索会挑竖着对齐的邻居，焦点在按钮/提示行上时按左会跳到隔壁组）。
                        // 焦点在已看完栏的卡上时必须放行——往左走归每张卡自己声明的 focusProperties 管。
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft &&
                                FinishedRowLeftNav.shouldInterceptLeft(
                                    // 跨 Tab 陈旧焦点防护：只在「已看完」Tab 才认焦点地图，其它 Tab 位次一律 -1
                                    FinishedRowLeftNav.effectiveFocusedIndex(
                                        selected == SettingTab.FINISHED, finishedIds, finishedFocused
                                    ),
                                    finishedIds.size
                                )
                            ) {
                                runCatching { railFocusers.getValue(selected).requestFocus() }
                                true
                            } else {
                                false
                            }
                        }
                ) {
                    val tab = selected
                    // 切 tab 回顶：每个 tab 各记一份偏移，从长列表切到短页不会停在半空
                    val contentScroll = remember(tab, diagnostics) { ScrollState(0) }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(contentScroll)
                            .padding(bottom = 48.dp)
                    ) {
                        when (tab) {
                            SettingTab.SOURCE -> SourceSitesPanel(
                                read = state.sourceRead,
                                retry = viewModel::retrySources,
                                sources = state.sources,
                                notice = visibleNotice?.text
                            )

                            SettingTab.FINISHED -> FinishedPanel(
                                read = state.finishedRead,
                                retry = viewModel::retryFinished,
                                finished = state.finished,
                                onVideoClick = onVideoClick,
                                cardFocusers = finishedFocusers,
                                cardFocused = finishedFocused,
                                railRequester = railFocusers.getValue(tab)
                            )

                            // 复查就地展开：左列那行「待查 N 部」只是摘要，点进来就是完整队列，
                            // 不再跳二级页（用户口径「采集复查不要二级页」）
                            SettingTab.REVIEW -> ReviewPanel(
                                pendingRead = state.pendingRead,
                                pendingCount = state.reviewPending,
                                settings = viewModel
                            )

                            SettingTab.STORAGE -> StoragePanel(
                                read = state.storageRead,
                                retry = viewModel::retryStorage,
                                imageCacheBytes = state.storage.imageCacheBytes,
                                libraryBytes = state.storage.libraryBytes,
                                onClearCache = viewModel::clearImageCache,
                                notice = visibleNotice?.text
                            )

                            SettingTab.BACKUP -> BackupPanel(
                                state = state.backup,
                                onExport = { shown ->
                                    if (viewModel.exportLibrary(shown)) {
                                        storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    }
                                },
                                onGrantStorage = {
                                    if (viewModel.requestBrowsePermission()) {
                                        storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    }
                                },
                                onRescan = viewModel::loadBackup,
                                onSelect = viewModel::selectBackup,
                                onConfirmRestore = viewModel::requestRestore,
                                onCancelSelection = viewModel::cancelRestoreSelection,
                                onCancelRestore = viewModel::cancelRestore,
                                onRestart = { stamp -> if (viewModel.canRestart(stamp)) restartApp(context) },
                                onAcknowledgeRecovery = viewModel::acknowledgeRecovery,
                                notice = visibleNotice?.text
                            )

                            SettingTab.ABOUT -> if (diagnostics) DiagnosticsPanel() else AboutPanel()
                        }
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
    summaryIsAccent: Boolean = false,
    onActivate: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val railColor = animateColorAsState(
        when {
            focused -> MaterialTheme.colorScheme.surfaceVariant
            selected -> MaterialTheme.colorScheme.surface
            else -> Color.Transparent
        }, Motion.spec(Motion.Focus), label = "railColor"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRoundRect(railColor.value, cornerRadius = CornerRadius(14.dp.toPx()))
            }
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
            .clickable {
                when {
                    !focused && !selected -> onFocus()
                    onActivate != null -> onActivate()
                    focused -> focusManager.moveFocus(FocusDirection.Right)
                    else -> onFocus()
                }
            }
            .padding(start = 22.dp, end = 18.dp, top = 16.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        // 选中 = 正红指示条（品牌/选中语义）；聚焦环才是鎏金（焦点语义）
                        if (selected || focused) {
                            MaterialTheme.colorScheme.primary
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
                    MaterialTheme.colorScheme.onSurface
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
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    summaryIsAccent -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 17.dp, top = 6.dp).reveal(summary)
            )
        }
    }
}

@Composable
private fun SourceSitesPanel(
    read: SectionRead,
    retry: () -> Unit,
    sources: List<SourceSiteDto>,
    notice: String?
) {
    SettingHeader("影视接口")
    ReadStatus("影视接口", read, retry)
    if (read == SectionRead.READY) SettingHint("当前已接入 ${sources.size} 个接口。")

    if (sources.isNotEmpty()) {
        SettingGroup {
            sources.forEachIndexed { index, site ->
                if (index > 0) SettingDivider()
                // 地址只作核对不作点击，但仍要能吃焦点：这串长列表整块滚在 verticalScroll 里，
                // 行不可聚焦时焦点一步就跳出面板，下面十几条接口到不了
                SettingTextRow(title = site.name, detail = site.apiUrl)
            }
        }
    }

    NoticeLine(notice)
}

@Composable
private fun FinishedPanel(
    read: SectionRead,
    retry: () -> Unit,
    finished: List<ProgressItemDto>,
    onVideoClick: (Long) -> Unit,
    cardFocusers: Map<Long, FocusRequester>,
    cardFocused: MutableMap<Long, Boolean>,
    railRequester: FocusRequester
) {
    SettingHeader("已看完")
    ReadStatus("已看完", read, retry)
    if (finished.isEmpty() && read == SectionRead.READY) {
        SettingHint("看到最后一集、且这一集看过 85% 的剧会出现在这里，首页那一栏就不再显示它们。")
    } else if (finished.isNotEmpty()) {
        // 每张卡把自己的抢焦位交给左边那一张当【左】的落点：声明式的边比按键派发里抢焦靠谱
        // （r4 量到 `requestFocus()` 在那儿静默无操作），最左那张声明给左列这一格。
        val ids = finished.map { it.videoId }
        val indexById = remember(ids) { ids.withIndex().associate { (index, id) -> id to index } }
        // 只报自己（不做"上一张失焦就清空"）是故意的：卡片之间焦点交接时两次的先后顺序不可依赖
        val cardModifier = remember(cardFocusers, cardFocused, indexById, railRequester) {
            { video: VideoBriefDto ->
                val index = indexById.getValue(video.id)
                val leftTarget = when (FinishedRowLeftNav.cardLeft(index)) {
                    FinishedCardLeft.Rail -> railRequester
                    FinishedCardLeft.PreviousCard -> cardFocusers.getValue(ids[index - 1])
                }
                Modifier
                    .focusRequester(cardFocusers.getValue(video.id))
                    .focusProperties { left = leftTarget }
                    .onFocusChanged { cardFocused[video.id] = it.hasFocus }
            }
        }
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
            cardModifier = cardModifier,
            modifier = Modifier.padding(top = 6.dp)
        )
        SettingHint("这些剧已经看完了。想再看一遍，从这里进去就行。")
    }
}

@Composable
private fun StoragePanel(
    read: SectionRead,
    retry: () -> Unit,
    imageCacheBytes: Long,
    libraryBytes: Long,
    onClearCache: () -> Unit,
    notice: String?
) {
    SettingHeader("存储空间")
    ReadStatus("存储统计", read, retry)
    if (read.hasValue) SettingGroup {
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
    NoticeLine(notice)
    SettingHint("清理只删除已下载的海报图片，影视列表和观看进度都不受影响；下次浏览会重新加载海报。")
}

/**
 * 片库备份（用户裁定的路线 D）：志愿者把片库连同观看进度拷到 U 盘，再在新盒子上恢复，
 * 全程不需要电脑、不需要 adb、也不需要临时调试包。
 *
 * 恢复是覆盖性的，所以一次按键只做一件事：挑一份 → 按【恢复这一份】arm → 再按一次才排进队列，
 * 真正换库发生在下一次启动（见 [com.redtv.tv.core.data.LibraryBackup.applyPendingRestore]）。
 */
@Composable
private fun BackupPanel(
    state: BackupUiState,
    onExport: (LibraryBackup.Volume) -> Unit,
    onGrantStorage: () -> Unit,
    onRescan: () -> Unit,
    onSelect: (LibraryBackup.Entry) -> Unit,
    onConfirmRestore: () -> Unit,
    onCancelSelection: () -> Unit,
    onCancelRestore: (String) -> Unit,
    onRestart: (String) -> Unit,
    onAcknowledgeRecovery: () -> Unit,
    notice: String?
) {
    // 重建横幅的落点：这一组本来就是"片库出事之后要来处置"的地方，从备份恢复的入口也在这里。
    // 放在最顶上是因为老人一进这页先看到的就是这一屏，不用为了那条横幅再翻下去找按钮。
    state.recoveryNotice?.let { text ->
        SettingHeader("片库重建")
        SettingHint(text)
        SettingGroup {
            SettingActionRow(text = "我知道这件事了，恢复自动采集", onClick = onAcknowledgeRecovery)
        }
    }
    // 反馈紧跟在按下的那颗按钮后面：这一组按完就整块消失，反馈要是沉到面板末尾，
    // 老人按下"我知道了"之后看到的是同一屏少了一块，不知道是自己按对了还是没按上
    NoticeLine(notice)

    state.restore.notice?.let { result ->
        SettingHeader("恢复结果")
        SettingHint(result)
    }
    val stamp = state.restore.stamp
    if (state.staged && stamp != null) {
        val date = if (stamp.isEmpty()) "旧版备份，日期未知" else LibraryBackupGate.readableStamp(stamp)
        SettingHeader("待重启恢复 · $date")
        SettingHint("下次启动将用这份备份覆盖本机片库和观看记录。备份之后新增的观看进度会丢失。")
        if (state.cancelling) {
            SettingHint("正在取消恢复…")
        } else {
            SettingGroup {
                SettingActionRow(text = "取消恢复", onClick = { onCancelRestore(stamp) })
                if (!state.busy && !state.authorizing) {
                    SettingDivider()
                    SettingActionRow(text = "重启应用完成恢复", onClick = { onRestart(stamp) })
                }
            }
        }
    }

    SettingHeader("片库备份")
    val target = state.exportVolume
    SettingGroup {
        SettingTextRow(
            title = "导出到",
            detail = when {
                state.scanning -> "正在检查可用位置…"
                target != null -> "${target.label} · ${target.dir.path}"
                else -> "没有可写位置"
            }
        )
    }
    if (!state.scanning) state.exportProblem?.let { SettingHint(it) }
    if (target != null && !state.scanning && state.exportProblem == null &&
        (!state.busy || state.operation == BackupOperation.EXPORT)
    ) {
        SettingHint("备份包含未加密的完整片库和观看记录，请核对上方位置并妥善保管文件。")
        if (!target.portable) SettingHint("这是应用目录，卸载应用或清除数据可能会删除这里的备份。")
        SettingGroup {
            SettingActionRow(
                text = when {
                    state.authorizing -> "等待授权…"
                    state.operation == BackupOperation.EXPORT -> "正在写入${target.label}，请勿拔出…"
                    state.permissionNeeded -> "授权并导出到${target.label}"
                    else -> "现在导出到${target.label}"
                },
                onClick = { onExport(target) }
            )
        }
    }
    if (!state.scanning && !state.busy && !state.authorizing) {
        SettingGroup {
            if (state.permissionNeeded) {
                SettingActionRow(text = "仅授权浏览备份", onClick = onGrantStorage)
                SettingDivider()
            }
            SettingActionRow(text = "重新扫描存储设备", onClick = onRescan)
        }
    }
    SettingHint("换机时，把存有备份的 U 盘插到另一台设备，在下方选择要恢复的文件。")

    SettingHeader("从备份恢复")
    when {
        state.scanning -> SettingHint("正在读备份列表…")
        state.scanFailed -> SettingHint("暂时无法核对备份，请重新扫描。")
        state.entries.isEmpty() -> SettingHint(
            "还没找到备份。请检查 U 盘的 redtv 文件夹，再重新扫描。"
        )

        else -> SettingGroup {
            state.entries.forEachIndexed { index, entry ->
                if (index > 0) SettingDivider()
                BackupEntryRow(
                    entry = entry,
                    picked = entry == state.selected,
                    onClick = if (entry.verdict == RestoreVerdict.OK && !state.busy && !state.authorizing) {
                        { onSelect(entry) }
                    } else {
                        null
                    }
                )
            }
        }
    }

    val picked = state.selected
    if (state.operation == BackupOperation.RESTORE) {
        when {
            state.cancelling -> SettingHint("正在取消本次校验，请等待暂存清理完成…")
            state.restoreWriting -> SettingHint("正在登记恢复，写入完成后可在重启前取消。")
            else -> {
                SettingHint("正在校验这份备份，尚未更换本机片库。")
                SettingGroup { SettingActionRow(text = "取消本次恢复", onClick = onCancelSelection) }
            }
        }
    } else if (picked != null && !state.busy && !state.authorizing && !state.scanning && !state.scanFailed) {
        SettingGroup {
            SettingActionRow(
                text = when {
                    state.armed -> "再按一次：换掉本机片库"
                    state.retryRestore -> "重试恢复这一份"
                    else -> "恢复这一份"
                },
                onClick = onConfirmRestore
            )
            SettingDivider()
            SettingActionRow(text = "取消选择", onClick = onCancelSelection)
        }
        // 后果只在按下去之前说一次：arm 之后还要读一遍长句子，等于给不可逆的操作加一次误按机会
        if (state.armed) {
            SettingHint(
                "换完重启后，这台机器的片库就是「${LibraryBackupGate.readableStamp(picked.stamp)}」那一份，" +
                    "原来的片库会被覆盖掉。30 秒内不按第二下就自动作废。"
            )
        }
    }
}

/** 一份备份列成一行：看得见的信息要够志愿者挑出"哪一份才是我要装的" */
@Composable
private fun BackupEntryRow(
    entry: LibraryBackup.Entry,
    picked: Boolean,
    onClick: (() -> Unit)?
) {
    SettingRow(
        title = "${entry.volume.label} · ${LibraryBackupGate.readableStamp(entry.stamp)}",
        value = if (entry.verdict == RestoreVerdict.OK) {
            (if (picked) "已选中 · " else "") + "${entry.liveCount} 部 · ${entry.progressCount} 条进度"
        } else {
            unusableLabel(entry.verdict)
        },
        valueIsAccent = picked,
        showChevron = onClick != null,
        onClick = onClick
    )
}

private fun unusableLabel(verdict: RestoreVerdict): String = when (verdict) {
    RestoreVerdict.NOT_SQLITE -> "不是备份文件"
    RestoreVerdict.CORRUPT -> "文件已损坏"
    RestoreVerdict.NOT_READABLE -> "读不到"
    RestoreVerdict.NO_FILE -> "已经不在了"
    RestoreVerdict.SCHEMA_MISMATCH -> "版本对不上"
    RestoreVerdict.OK -> "可以恢复"
}

/**
 * 换库发生在下一次进程启动（Room 开库之前），所以排好恢复后必须真重启一次：
 * 只 finish() 会被任务栈接住，ServiceLocator.init 根本不重跑，恢复就永远排在队里。
 */
private fun restartApp(context: Context) {
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        runCatching { context.startActivity(this) }
    }
    exitProcess(0)
}

@Composable
private fun AboutPanel() {
    SettingHeader("关于")
    val versionName = readVersionName()
    SettingGroup {
        SettingRow(title = "应用名称", value = stringResource(R.string.app_name))
        SettingDivider()
        SettingRow(title = "版本", value = versionName)
    }
    // 应用说明只读。展开诊断的操作在左栏，说明文字不接收焦点。
    SettingGroup {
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
    SettingHint("在左列「关于」按确定展开诊断，再按一次收起。")
}

@Composable
private fun DiagnosticsPanel() {
    SettingHeader("诊断信息")
    SettingHint("按右查看诊断，按左回到「关于」，再按确定收起。")
    val recentLogs = RedLogger.snapshotText(12)
    val stabilitySummary = PlayerDiagnostics.summarizeRecent(12)
    val context = LocalContext.current
    // 2026-12-18 诊断增强：最近一次崩溃的首行摘要（落盘在私有目录，不进日志快照）
    val crashSummary = remember(context) {
        com.redtv.tv.core.util.CrashRecorder.latestSummary(java.io.File(context.filesDir, "diagnostics"))
    }

    SettingGroup(focusable = true) {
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

    SettingGroup(focusable = true) {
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

    SettingGroup(focusable = true) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "最近崩溃记录",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = crashSummary ?: "暂无崩溃记录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3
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
