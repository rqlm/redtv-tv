package com.redtv.tv.core.data

import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Verdict
import com.redtv.tv.core.common.VideoNormalizer

/**
 * UI 层通用的数据传输对象（Room ↔ UI 映射）
 */

data class VideoBriefDto(
    val id: Long = 0,
    val title: String = "",
    val year: String? = null,
    val category: String? = null,
    val coverUrl: String? = null,
    val episodeCount: Int = 0
) {
    companion object {
        /**
         * 首页目录里这一格还没取到卡面时的顶位。
         *
         * 用空字段而不是新组件：`coverUrl=null` 走的正是海报加载失败露灰底那条既有路径，
         * 组合树与改造前逐像素一致（用户裁定 O2「灰底占位不算动界面」）。
         * 它存在的另一半理由是**页长**：分页按下标取卡，少一条就会让整页漂移，
         * 所以"条目刚被打成墓碑、回表查不到"也必须有个东西顶上那一格。
         */
        fun placeholder(id: Long) = VideoBriefDto(id = id)
    }
}

data class ProgressItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val coverUrl: String? = null,
    val category: String? = null,
    val episodeIndex: Int = 0,
    val positionSec: Int = 0,
    val durationSec: Int = 0,
    /** 看到最后一集且这一集看过 85%：首页三栏把它剔出去，「继续观看」仍旧展示（2026-10-18 裁定），设置页「已看完」按它列全量 */
    val finished: Boolean = false
)

/** 首页一屏的四个数据块，字段与 HomeUiState 一一对应 */
data class HomeScreenDto(
    val featured: List<VideoBriefDto> = emptyList(),
    val latest: List<VideoBriefDto> = emptyList(),
    val continueWatch: List<ProgressItemDto> = emptyList(),
    /**
     * 「全部影视」的目录：已滤掉已看完、已按目录序，只有 id。
     *
     * 取代改造前的 `allVideos: List<VideoBriefDto>`——那一栏的序/滤/计数由这份全量 id 权威决定，
     * 卡面按下标窗口回表取（CatalogIdPagingSource）。
     * 表头那个「(N部)」就是它的长度，因此不再有 1500 条封顶。
     */
    val catalogIds: List<Long> = emptyList(),
    /** 片库最终查键时已不可见的进度或卡片。与仅仅看完而隐藏的条目分开。 */
    val unavailableIds: Set<Long> = emptySet()
)

/** 设置页「影视接口」列表项 */
data class SourceSiteDto(
    val id: Long = 0,
    val name: String = "",
    val apiUrl: String = ""
)

/** 设置页「存储」：图片缓存可以清，片库数据库不能清 */
data class StorageDto(
    val imageCacheBytes: Long = 0,
    val libraryBytes: Long = 0
)

data class EpisodeDto(
    val episodeIndex: Int = 0,
    val episodeName: String? = null
)

data class LineDto(
    val lineKey: String = "",
    val lineName: String = "",
    val weight: Int = 0,
    val episodes: List<EpisodeDto> = emptyList()
)

/** 测速候选：一条线路在某集上实际要拉的那个播放地址 */
data class LineCandidateDto(
    val lineKey: String = "",
    val playUrl: String = ""
)

data class VideoDetailDto(
    val id: Long = 0,
    val title: String = "",
    val year: String? = null,
    val category: String? = null,
    val area: String? = null,
    val coverUrl: String? = null,
    val description: String? = null,
    val lines: List<LineDto> = emptyList(),
    val resumeEpisodeIndex: Int? = null,
    val resumePositionSec: Int? = null,
    val resumeLineKey: String? = null
)

/** 单部影片的续播点：详情页返回时只补读这一条，不重拉整页线路 */
data class WatchResumeDto(
    val episodeIndex: Int = 0,
    val positionSec: Int = 0,
    val lineKey: String? = null
)

/**
 * 采后复查队列里的一条：上次复查之后自己长进片库的活条目，连同它的红线证据。
 *
 * 两条豆瓣证据分开摆，不合成"有证据/无证据"一句话：**在片单 ≠ 保留理由**，
 * 最终判据是简介，所以人得自己看这两条各自成不成立。
 *
 * `redFit` 是本地模型给的符合度，**不是第三份豆瓣证据**，别和上面两条混着读。
 */
data class ReviewItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val year: String = "",
    val synopsis: String = "",
    val category: String = "",
    val sourceName: String = "",
    val lineCount: Int = 0,
    val episodeCount: Int = 0,
    val collectedAt: Long = 0,
    val doubanListed: Boolean = false,
    val synopsisListed: Boolean = false,
    /** 符合度 0~1；[FilterModel.UNSCORED]＝没算（模型没装或这一条没命中任何通道） */
    val redFit: Double = FilterModel.UNSCORED,
    /** 最像非红的那一片（去掉了通道前缀），空串＝新通道或不曾命中 */
    val notRedReason: String = "",
    /**
     * 那一片是从哪儿来的：`mod1`＝新模型（无片段证据，页面不编）/
     * `synopsis`＝旧模型简介通道 / `title_fallback`＝旧模型但本条简介不足 / `title`＝旧模型无简介通道 / 空＝没算。
     */
    val notRedReasonSource: String = "",
    /** 库内三态：1 符合 / 2 待确认 / 0 不符合（本页只列 1 与 2） */
    val mod1State: Int = FilterRouter.STATE_FIT,
    val progressCount: Int = 0
) {
    /** 页面上要标红的三种情形：豆瓣两份证据都查不到这个名字，或者题名长得反常 */
    val needsAttention: Boolean get() = needsAttentionOf(title, doubanListed, synopsisListed)

    /** 题名长得不像剧名（归一后 ≥12 字）：第三条独立线索，只标红不拒收。由题名自己算出，不留给调用方忘了传 */
    val titleTooLong: Boolean get() = VideoNormalizer.isLongTitle(title)
}

/** 证据缺口：豆瓣两份证据都查不到这个名字，或题名长得不像剧名。实例与计数两条路共用这一份口径 */
internal fun needsAttentionOf(title: String, doubanListed: Boolean, synopsisListed: Boolean): Boolean =
    VideoNormalizer.isLongTitle(title) || (!doubanListed && !synopsisListed)

/**
 * 复查队列一页。
 *
 * `since` 为上批边界，`scannedUntil` 为本页按时间、ID 升序截断后的最后一行。
 * 空页没有新边界。展示时按分数重排、逐条清退都不会改变它。
 *
 * `modelMissing`＝本地模型没装好或权重为空：此时保留库内三态、不为页内行重算，
 * 只影响页头那句解释文字（入选判据在 SQL 上，队列内容不变）。
 */
data class ReviewQueueDto(
    val items: List<ReviewItemDto> = emptyList(),
    val since: ReviewPosition = ReviewPosition(0, 0),
    val truncated: Boolean = false,
    val scannedUntil: ReviewPosition? = null,
    val modelMissing: Boolean = false
)

/** 拦停卡片的判断材料。来源和简介可缺失，线路数不代表可播性。 */
data class BlockedItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val year: String = "",
    val lineCount: Int = 0,
    val collectedAt: Long = 0,
    val sourceName: String = "",
    val category: String = "",
    val synopsis: String = ""
)

/** 总量用于说明，是否可继续翻页只看本次查询有没有读到下一条。 */
data class BlockedPageDto(
    val items: List<BlockedItemDto> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false
)

/** 把一次 [Verdict] 贴进展示字段：分数、理由、来路、三态同源，不会出现"分数是新的、理由是旧的" */
internal fun ReviewItemDto.withVerdict(v: Verdict): ReviewItemDto = copy(
    redFit = v.fit,
    notRedReason = v.reason,
    notRedReasonSource = v.source,
    mod1State = v.state
)
