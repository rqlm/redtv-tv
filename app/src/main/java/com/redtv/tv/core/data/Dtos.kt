package com.redtv.tv.core.data

import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer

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
    val catalogIds: List<Long> = emptyList()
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
 * `notRedScore` 是本地模型给的分，**不是第三份豆瓣证据**，别和上面两条混着读。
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
    /** 模型给出的「非红置信度」，0~1；FilterModel.UNSCORED＝模型没装或读坏了 */
    val notRedScore: Double = FilterModel.UNSCORED,
    /** 最像非红的那一片（去掉了通道前缀），空串＝一个特征都没命中 */
    val notRedReason: String = "",
    /**
     * 那一片是从哪儿来的：`synopsis`＝简介通道 / `title_fallback`＝装了会看简介的模型，
     * 但**这一条**的简介不够长，退回题名 / `title`＝装的旧模型，压根没有简介通道 / 空＝没算。
     *
     * 页面那句角标全靠它，而且不能省成两级：`title_fallback` 与 `title` 的分数一模一样，
     * 人的处置却正好相反（前者是去补简介，后者是该换包/重训）。见 `reasonSource`。
     */
    val notRedReasonSource: String = ""
) {
    /** 页面上要标红的三种情形：豆瓣两份证据都查不到这个名字，或者题名长得反常 */
    val needsAttention: Boolean get() = needsAttentionOf(title, doubanListed, synopsisListed)

    /** 题名长得不像剧名（归一后 ≥12 字）：第三条独立线索，只标红不拒收。由题名自己算出，不留给调用方忘了传 */
    val titleTooLong: Boolean get() = VideoNormalizer.isLongTitle(title)

    /** 模型拿不准、值得人看一眼的：与 PC 端 `ReviewQueue.admitted` 同一判据（spec §7.2） */
    val doubtful: Boolean get() = isDoubtful(notRedScore, needsAttention)

    companion object {
        /**
         * 存疑线：模型给的「非红置信度」到它就列进复查页。
         *
         * 与 `:tools:trainer` 的 `ReviewQueue.LINE` 是**同一个数**（spec §7.2 的 0.75）。
         * 两个模块不共享代码，所以两边各写一份：改这里必须连同 trainer 那份一起改，
         * 各自的单测（`ReviewDoubtWindowTest` / `ReviewQueueTest`）钉住自己这一侧。
         */
        const val DOUBT_LINE = 0.75
    }
}

/** 证据缺口：豆瓣两份证据都查不到这个名字，或题名长得不像剧名。实例与计数两条路共用这一份口径 */
internal fun needsAttentionOf(title: String, doubanListed: Boolean, synopsisListed: Boolean): Boolean =
    VideoNormalizer.isLongTitle(title) || (!doubanListed && !synopsisListed)

/** 「模型拿不准」的唯一判据：到线 **或** 证据有缺口，任一成立 */
internal fun isDoubtful(score: Double, needsAttention: Boolean): Boolean =
    needsAttention || score >= ReviewItemDto.DOUBT_LINE

/**
 * 复查队列一页。
 *
 * `sinceMs` 是上次复查的游标；`scannedUntilMs` 是这一轮仓库**看了一眼的最后一行**的入库时间
 * （不是展示项的最大值——展示项已被筛过、也按分数重排过），「本次复查已完成」就推它。
 * 一行都没扫到时是 0，页面据此判断「本轮没有可记的」，不写游标。
 *
 * `modelMissing`＝本地模型没装好或权重为空：这一页没筛，退回「列出全部新增」。
 */
data class ReviewQueueDto(
    val items: List<ReviewItemDto> = emptyList(),
    val sinceMs: Long = 0,
    val truncated: Boolean = false,
    val scannedUntilMs: Long = 0,
    val modelMissing: Boolean = false
)

/**
 * 拦停分区的一行。
 *
 * **列比 [ReviewItemDto] 少是有意的**：这一区间的原话是「可查、可一键复活」，人要判断的只有
 * "它是谁、什么时候进来的、有几条线路"，所以简介、豆瓣两份证据、集数、模型分一概不带——
 * `sourceName` 也不带，拦停卡片因此显示「来源未知」，那是 DTO 真没有这一列，不是页面忘了显示。
 *
 * 要加列得四处一起动：`getBlockedRows` 的 SELECT、`BlockedRow`、这里的字段、`BlockedCard` 的排版。
 * 漏一处的后果是页面凭空显示空值，所以 [BlockedPartitionDtoConsistencyTest] 把这份字段清单钉住了：
 * 这里多出任何一列，那条测试先红，红信息会告诉你上面四处都要改。
 * `lineCount` 的口径与复查分区逐字同一段 SQL（同一份守卫的另一条）。
 */
data class BlockedItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val year: String = "",
    val lineCount: Int = 0,
    val collectedAt: Long = 0
)

/** 拦停分区的一页：total 是拦停总数，页脚那句「共 N 条」靠它 */
data class BlockedPageDto(
    val items: List<BlockedItemDto> = emptyList(),
    val total: Int = 0
)
