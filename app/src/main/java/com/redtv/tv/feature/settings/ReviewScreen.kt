package com.redtv.tv.feature.settings

import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.data.BlockedItemDto
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.di.rememberAppContainer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 设置页右栏的「采集复查」面板：只列接口自己采回来、且本地模型判成**待确认**的条目，
 * 逐条给证据、确认后仅清退本片；下半部是模型拦停分区（已隐藏、可放行）。
 *
 * 面板不再单独占一页：进这一组就是复查现场，按【左】回左列，BACK 退回首页。
 * 版式沿用设置那一脉的分组卡片（用户口径"设置页 要按照一个UI风格设置"），
 * 一条片子一块面板：片名行 → 证据与简介 → 「清退这一部」。
 *
 * @param settings 复查更新时同步左列的待查数
 */
@Composable
internal fun ReviewPanel(
    viewModel: ReviewViewModel = viewModel(factory = ReviewViewModel.factory(rememberAppContainer())),
    pendingRead: SectionRead,
    pendingCount: Int,
    settings: SettingsViewModel
) {
    val state by viewModel.uiState.collectAsState()

    // 构造时 init 已经读过一次；每次被选进这一组再读一次（VM 里会复用在途请求，不会白查两遍），
    // 否则退出再进来看到的还是进设置页那一刻的队列
    LaunchedEffect(Unit) { viewModel.load() }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.cancelPurge()
            viewModel.clearNotice()
        }
    }
    state.pendingPurge?.let { prompt ->
        key(prompt) {
            PurgeDialog(prompt.item, onCancel = viewModel::cancelPurge, onConfirm = { viewModel.confirmPurge(prompt) })
        }
    }

    LaunchedEffect(viewModel, settings) { settings.observeReview(viewModel.uiState) }

    LaunchedEffect(state.batchNotice) {
        if (state.batchNotice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearBatchNotice()
        }
    }

    // 在用户明确要求换批时把落点移到批首，异步结果回来时不再请求焦点。
    val batchStart = remember { FocusRequester() }
    Column {
        SettingHeader("采集复查")
        SettingGroup(Modifier.focusRequester(batchStart), focusable = true) {
            if (pendingRead.hasValue) {
                SettingHint(
                    when (pendingRead) {
                        SectionRead.READY -> "待查 $pendingCount 部"
                        SectionRead.REFRESHING -> "上次待查 $pendingCount 部，正在刷新…"
                        else -> "上次待查 $pendingCount 部"
                    }
                )
            }
            SettingHint(
                when {
                    state.marking -> "正在记录本批…"
                    state.batchNotice != null -> state.batchNotice.orEmpty()
                    state.awaitingNextBatch && state.queueRead.failed -> "本批已记录，后续条目尚未读到。"
                    state.awaitingNextBatch -> "本批已记录，正在核对后续条目。"
                    else -> "待查队列"
                }
            )
        }
        // 刷新时复用原计数行，避免从长列表上方插入再撤下一行。
        if (pendingRead != SectionRead.REFRESHING) ReadStatus("待查数", pendingRead, settings::refreshReviewPending)
        ReadStatus("待查队列", state.queueRead) {
            batchStart.requestFocus()
            viewModel.retryQueue()
        }
        if (state.queueRead.hasValue) {
            SettingHint(
                if (state.modelMissing) {
                    "本地过滤模型没装好：这一页按库里已经判好的三态列待确认条目，不会退回列全部新增。" +
                        "红线口径：只收抗战、谍战、革命历史这类红色电视剧，拿不准的就退掉。"
                } else {
                    "只列模型判成「待确认」的新采条目：模型判符合的已经进了片库，不会出现在这里。" +
                        "红线口径：只收抗战、谍战、革命历史这类红色电视剧，拿不准的就退掉。"
                }
            )
            if (state.queueRead == SectionRead.READY) {
                if (state.items.isEmpty()) {
                    SettingGroup(focusable = true) {
                        SettingHint(
                            if (state.scannedUntil != null) "本批已无待查条目，请确认完成本批。"
                            else "当前没有待确认的新条目。"
                        )
                    }
                } else {
                    SettingHint(
                        if (state.truncated) "本批 ${state.items.size} 部，确认完成后会显示下一批。"
                        else "本批 ${state.items.size} 部，已是最后一批。"
                    )
                }
            }
            val canDecide = state.queueRead == SectionRead.READY && !state.marking
            state.queueCards.forEach { item ->
                key(item.videoId) {
                    val result = state.purgeResult?.takeIf { it.item.videoId == item.videoId }
                    ReviewCard(
                        item, state.purgingId == item.videoId, canDecide,
                        result?.text, result != null && item !in state.items
                    ) { viewModel.purge(item) }
                }
            }
            // 全批清退后显示项为空，扫描边界仍有效，必须保留完批入口。
            val boundary = state.scannedUntil
            if (state.queueRead == SectionRead.READY && boundary != null && boundary > state.since) {
                SettingGroup {
                    val onDone = {
                        viewModel.requestMarkDone()
                        if (viewModel.uiState.value.marking) batchStart.requestFocus()
                    }
                    SettingActionRow(
                        text = when {
                            state.marking -> "正在记录本批…"
                            state.confirmMarkDone -> "再按一次，确认完成本批"
                            state.truncated -> "完成本批并查看下一批"
                            else -> "本次复查已完成"
                        },
                        onClick = onDone,
                        modifier = shortPressOnly(onDone)
                    )
                    if (state.confirmMarkDone) {
                        SettingDivider()
                        SettingHint(
                            "确认后，本批将不再列为待查，仍在片库的影片不会删除。" +
                                "请先逐条核对并清退不符合的影片。30 秒内未确认会自动取消。"
                        )
                    }
                }
            }
        }
        BlockedSection(state, viewModel::retryBlocked, viewModel::olderBlocked, viewModel::newerBlocked, viewModel::release)
    }
}

@Composable
internal fun BlockedSection(
    state: ReviewUiState,
    onRetry: () -> Unit,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onRelease: (BlockedItemDto) -> Unit
) {
    val pageStart = remember { FocusRequester() }
    val current = state.blockedRead == SectionRead.READY
    SettingGroup(Modifier.focusRequester(pageStart), focusable = true) {
        SettingHeader("模型拦停")
        if (current && state.blocked.isEmpty()) {
            SettingHint(if (state.blockedTotal == 0) "暂无拦停条目。" else "本页已无拦停条目，可返回较新一页。")
        }
        if (state.blocked.isNotEmpty()) {
            val prefix = if (current) "" else "上次读取 · "
            SettingHint(
                "${prefix}模型拦停共 ${state.blockedTotal} 条。第 ${state.blockedPage} 页，显示 ${state.blocked.size} 条。" +
                    "只在确认符合红色主题后放行。"
            )
        }
    }
    ReadStatus("拦停列表", state.blockedRead) {
        pageStart.requestFocus()
        onRetry()
    }
    if (current && state.blockedPage > 1) {
        SettingGroup {
            SettingActionRow("返回较新一页", onClick = {
                if (state.releasingId == null) {
                    pageStart.requestFocus()
                    onNewer()
                }
            })
        }
    }
    state.blockedCards.forEach { item ->
        key(item.videoId) {
            val result = state.releaseResult?.takeIf { it.item.videoId == item.videoId }
            BlockedCard(
                item, current, state.releasingId == item.videoId,
                result?.text, result != null && item !in state.blocked
            ) { onRelease(item) }
        }
    }
    if (current && state.hasOlderBlocked) {
        SettingGroup {
            SettingActionRow("查看更早", onClick = {
                if (state.releasingId == null) {
                    pageStart.requestFocus()
                    onOlder()
                }
            })
        }
    }
}

@Composable
private fun PurgeDialog(item: ReviewItemDto, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val cancel = remember { FocusRequester() }
    Dialog(onDismissRequest = onCancel) {
        SettingGroup {
            SettingHint("清退《${item.title}》（${item.year.ifBlank { "年份未知" }}）？")
            SettingHint("仅本机生效。影片和线路将下架，以后不再采回。")
            SettingHint(
                if (item.progressCount == 0) "本机没有这部影片的观看进度。"
                else "将删除这部影片的 ${item.progressCount} 条观看进度，无法撤销。"
            )
            SettingDivider()
            SettingActionRow("取消", onCancel, Modifier.focusRequester(cancel))
            SettingDivider()
            SettingActionRow("确认清退这一部", onConfirm, shortPressOnly(onConfirm))
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}

/** 只接受从本按钮开始、未重复的短按。抬起事件不能跨窗口确认。 */
internal class PurgeKeyPress {
    private var armed = false

    fun accept(down: Boolean, repeat: Int, elapsed: Long, timeout: Int): Boolean {
        val accept = !down && armed && repeat == 0 && elapsed < timeout
        armed = down && repeat == 0
        return accept
    }
}

@Composable
private fun shortPressOnly(onClick: () -> Unit): Modifier {
    val press = remember { PurgeKeyPress() }
    return Modifier.onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> {
                val accepted = press.accept(
                    key.action == KeyEvent.ACTION_DOWN, key.repeatCount,
                    key.eventTime - key.downTime, ViewConfiguration.getLongPressTimeout()
                )
                if (accepted && key.action == KeyEvent.ACTION_UP && !key.isCanceled) onClick()
                true
            }
            else -> false
        }
    }
}

@Composable
private fun ReviewAction(
    current: Boolean, label: String, result: String?, completed: Boolean, onClick: () -> Unit
) {
    if (!current) {
        if (result != null) SettingHint(result)
        return
    }
    // 成功后仍是同一个焦点节点。只有用户主动按确定才移动，不能重放先前的写入。
    val focus = LocalFocusManager.current
    val action: () -> Unit = if (completed) {
        { if (!focus.moveFocus(FocusDirection.Down)) focus.moveFocus(FocusDirection.Up) }
    } else onClick
    SettingDivider()
    SettingActionRow(
        text = when {
            completed -> "$result · 按确定继续"
            result != null -> "$result · $label"
            else -> label
        },
        onClick = action,
        modifier = shortPressOnly(action)
    )
}

@Composable
private fun ReviewCard(
    item: ReviewItemDto, purging: Boolean, current: Boolean, result: String?, completed: Boolean, onPurge: () -> Unit
) {
    SettingGroup(focusable = !current) {
        SettingRow(
            title = item.title,
            value = listOf(item.year, "共${item.episodeCount}集", "${item.lineCount}条线路")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        )
        SettingDivider()
        Column(
            modifier = Modifier.padding(
                horizontal = 20.dp,
                vertical = 14.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            suspectBadge(item)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            Text(
                text = evidenceText(item),
                style = MaterialTheme.typography.bodyMedium,
                // needsAttention 的条目（豆瓣两份证据都缺、或题名反常）是本页要盯的：给它红色，别让人自己数
                color = if (item.needsAttention) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                text = "来源 ${item.sourceName.ifBlank { "未知接口" }} · " +
                    "入库 ${COLLECTED_AT_FORMAT.format(Date(item.collectedAt))}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = item.synopsisText(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 6
            )
        }
        ReviewAction(current, if (purging) "正在清退…" else "清退这一部（仅本机）", result, completed, onPurge)
    }
}

@Composable
private fun BlockedCard(
    item: BlockedItemDto, current: Boolean, releasing: Boolean, result: String?, completed: Boolean, onRelease: () -> Unit
) {
    SettingGroup(focusable = !current) {
        SettingRow(
            title = item.title,
            value = listOf(item.year, "${item.lineCount}条线路")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        )
        SettingDivider()
        SettingHint(blockedEvidence(item))
        ReviewAction(current, if (releasing) "正在放行…" else "放行这一部，放回片库", result, completed, onRelease)
    }
}

internal fun blockedEvidence(item: BlockedItemDto): String = buildString {
    append(if (item.sourceName.isBlank()) "来源未知" else "来源 ${item.sourceName}")
    append(" · 入库 ${COLLECTED_AT_FORMAT.format(Date(item.collectedAt))}")
    if (item.category.isNotBlank()) append(" · 分类「${item.category}」")
    append("\n").append(synopsisText(item.synopsis))
    append(if (item.lineCount == 0) "\n目前没有线路，放行后仍无法播放。" else "\n放行只修改片库状态，未验证线路能否播放。")
}

/** 豆瓣片单与简介总表是两份独立证据，分开列：**在片单 ≠ 保留理由**，最终判据是简介 */
internal fun evidenceText(item: ReviewItemDto): String {
    val douban = when {
        item.doubanListed && item.synopsisListed -> "豆瓣片单与简介总表都有同名条目"
        item.doubanListed -> "豆瓣片单里有同名同年条目"
        item.synopsisListed -> "简介总表里有同名条目"
        else -> "无豆瓣证据：片单和简介总表都查不到这个名字"
    }
    // 题名长度不是豆瓣证据，单独挂一句，免得被读成"第三条证据"；它只解释这一行为什么标红
    val longTitle = if (item.titleTooLong) "；题名超过 12 字，不像剧名" else ""
    val category = if (item.category.isNotBlank()) " · 分类「${item.category}」" else ""
    return "$douban$longTitle$category"
}

/**
 * 「疑似非红」/「模型判…」角标，两条通道各说一句、各挂各的：
 * - 新通道（`notRedReasonSource == [com.redtv.tv.core.common.FilterRouter.MODEL_SOURCE]`）：
 *   **只要算过就挂**，文案是「模型判三态 · 符合度 N%」。它不产出片段证据（`notRedReason` 恒空），
 *   所以这一句绝不写「某某片段」——那等于让人去核对一段根本不存在的原文；
 * - 旧 n-gram 通道：**算过且命中了至少一个特征**（`notRedReason` 非空）才挂，文案仍是
 *   「疑似非红 N% · 来路里的「片段」」。N 是非红置信度，由 `100 - 符合度` 还原
 *   （DTO 里存的 `redFit` 是符合度，见 [com.redtv.tv.core.data.ReviewItemDto.redFit]）。
 *   没命中就不挂——一屏 50% 的角标等于没有角标，只会让人以为模型在瞎说。
 * - 没算（[com.redtv.tv.core.common.FilterModel.UNSCORED]）两条都不挂。
 *
 * 旧通道那半句必须写明证据是从哪儿来的（[com.redtv.tv.core.data.ReviewItemDto.notRedReasonSource]）：
 * 这一版模型的判据是简介，题名只在简介不足时兜底。同一个 91% 挂在「简介里的」和挂在
 * 「题名（简介不足）里的」，人的处置是两件事——前者看剧情、后者去补简介；写成同一句就会误导。
 * **只改这一行字的措辞**，卡片布局、焦点顺序、条目结构一概不动（项目硬约束：功能不变 + UI 不变）。
 */
internal fun suspectBadge(item: ReviewItemDto): String? {
    if (item.redFit < 0.0) return null
    val pct = (item.redFit * 100).roundToInt().coerceIn(0, 100)
    if (item.notRedReasonSource == FilterRouter.MODEL_SOURCE) {
        val state = when (item.mod1State) {
            FilterRouter.STATE_FIT -> "符合"
            FilterRouter.STATE_DOUBT -> "待确认"
            else -> "不符合"
        }
        return "模型判$state · 符合度 $pct%"
    }
    if (item.notRedReason.isEmpty()) return null
    val where = when (item.notRedReasonSource) {
        "synopsis" -> "简介里的"
        "title_fallback" -> "题名（简介不足）里的"
        else -> "题名里的"
    }
    return "疑似非红 ${100 - pct}% · $where「${item.notRedReason}」"
}

/** 简介在库里存的是源站原文，可能带换行；页面上只给人看前 80 字，够判"是不是红色"了 */
internal fun ReviewItemDto.synopsisText(): String = synopsisText(synopsis)

private fun synopsisText(synopsis: String): String {
    val flat = synopsis.replace('\n', ' ').replace('\r', ' ').trim()
    return if (flat.isEmpty()) "（源站没给简介）" else if (flat.length > 80) flat.take(80) + "…" else flat
}

private val COLLECTED_AT_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
