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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.core.data.BlockedItemDto
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.spider.FilterRouter
import com.redtv.tv.ui.components.ScreenHeader
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 采后复查页：只列接口自己采回来、且本地模型拿不准的新增条目，逐条给证据、逐条一键退。
 *
 * 版式沿用设置那一脉的分组卡片（用户口径"设置页 要按照一个UI风格设置"），
 * 一条片子一块面板：片名行 → 证据与简介 → 「清退这一部」。
 */
@Composable
fun ReviewScreen(
    onBack: () -> Unit,
    viewModel: ReviewViewModel = viewModel(factory = ReviewViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 48.dp)
    ) {
        ScreenHeader(
            title = "采后复查",
            onBack = onBack,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        // 同设置页：composable lambda 里提前 return 会让 Compose 组结构对不上，loading 换内容时直接崩
        if (state.isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 24.dp, top = 32.dp)
            )
        } else {
            SettingHint(
                if (state.modelMissing) {
                    "本地过滤模型没装好，这一页暂时列全部新增，没法只挑模型拿不准的。" +
                        "红线口径：只收抗战、谍战、革命历史这类红色电视剧，拿不准的就退掉。"
                } else {
                    "只列模型拿不准的新采条目：简介像非红（简介不足时看题名），或者豆瓣证据有缺口。" +
                        "红线口径：只收抗战、谍战、革命历史这类红色电视剧，拿不准的就退掉。"
                }
            )
            if (state.items.isEmpty()) {
                SettingHint(
                    if (state.modelMissing) "自上次复查以来没有新增条目。" else "没有模型存疑的新条目。"
                )
            } else {
                state.items.forEach { item ->
                    ReviewCard(item = item, onPurge = { viewModel.purge(item) })
                }
                if (state.truncated) {
                    val over = if (state.modelMissing) "新增" else "存疑"
                    SettingHint(
                        "${over}超过 ${state.items.size} 部，这里先列最早这些；先把该退的退完，" +
                            "点「本次复查已完成」后再进来接着看较新的。"
                    )
                }
                SettingGroup {
                    SettingActionRow(
                        text = if (state.confirmMarkDone) "再按一次：结束本轮复查" else "本次复查已完成",
                        onClick = viewModel::requestMarkDone
                    )
                    // 第一次按只把后果摆出来，不写游标；这一行必须写在按钮下面，让人抬手之前就看见
                    if (state.confirmMarkDone) {
                        SettingDivider()
                        SettingHint(
                            "按下去这一轮的待查条目就不再列出来了（片子还在片库里，接口也照样继续采）。" +
                                "要退的先退完；半分钟内不按第二下，这一行自己收回。"
                        )
                    }
                }
            }
            if (state.blockedTotal > 0) {
                SettingDivider()
                SettingHint(
                    "下面这些是本地模型判成「不像红色主题」、已经被暂存在片库之外的条目。" +
                        "它们不会出现在首页、也播不了；确认想看的按「放行」就放回去。" +
                        "共 ${state.blockedTotal} 条，这里显示 ${state.blocked.size} 条。"
                )
                state.blocked.forEach { item ->
                    BlockedCard(item = item, onRelease = { viewModel.release(item) })
                }
            }
            NoticeLine(state.notice)
        }
    }
}

@Composable
private fun ReviewCard(item: ReviewItemDto, onPurge: () -> Unit) {
    SettingGroup {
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
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = evidenceText(item),
                style = MaterialTheme.typography.bodyMedium,
                // needsAttention 的条目（豆瓣两份证据都缺、或题名反常）是本页要盯的：给它红色，别让人自己数
                color = if (item.needsAttention) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondary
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
        SettingDivider()
        SettingActionRow(text = "清退这一部（下架，不再采回）", onClick = onPurge)
    }
}

@Composable
private fun BlockedCard(item: BlockedItemDto, onRelease: () -> Unit) {
    SettingGroup {
        SettingRow(
            title = item.title,
            value = listOf(item.year, "${item.lineCount}条线路")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        )
        SettingDivider()
        // 拦停行没有 sourceName 字段（BlockedItemDto 五列里就没它），别去 DTO 里凭空造，直接写「来源未知」
        SettingHint("来源未知 · 入库 " + COLLECTED_AT_FORMAT.format(Date(item.collectedAt)))
        SettingDivider()
        SettingActionRow(text = "放行这一部（放回片库，立刻能播）", onClick = onRelease)
    }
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
 * - 新通道（`notRedReasonSource == [com.redtv.tv.core.spider.FilterRouter.MODEL_SOURCE]`）：
 *   **只要算过就挂**，文案是「模型判三态 · 符合度 N%」。它不产出片段证据（`notRedReason` 恒空），
 *   所以这一句绝不写「某某片段」——那等于让人去核对一段根本不存在的原文；
 * - 旧 n-gram 通道：**算过且命中了至少一个特征**（`notRedReason` 非空）才挂，文案仍是
 *   「疑似非红 N% · 来路里的「片段」」。N 是非红置信度，由 `100 - 符合度` 还原
 *   （DTO 里存的 `redFit` 是符合度，见 [com.redtv.tv.core.data.ReviewItemDto.redFit]）。
 *   没命中就不挂——一屏 50% 的角标等于没有角标，只会让人以为模型在瞎说。
 * - 没算（[com.redtv.tv.core.spider.FilterModel.UNSCORED]）两条都不挂。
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
internal fun ReviewItemDto.synopsisText(): String {
    val flat = synopsis.replace('\n', ' ').replace('\r', ' ').trim()
    return if (flat.isEmpty()) "（源站没给简介）" else if (flat.length > 80) flat.take(80) + "…" else flat
}

private val COLLECTED_AT_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
