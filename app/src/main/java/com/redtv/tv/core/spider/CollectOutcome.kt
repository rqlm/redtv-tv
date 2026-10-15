package com.redtv.tv.core.spider

/**
 * 一轮采集的结果判定。剥成不依赖 Android 的纯对象，是因为"五个源挂了三个算不算成功"
 * 这件事过去只在日志里各说各话：逐源异常被吞掉、总数照加、上层看到 error 为空就按完全成功记时间戳，
 * 于是挂掉的源要等下一个补采窗口才有机会重来。判断必须能钉在单测里。
 */

/** 一个源这轮的成绩。counters 与 CollectResult 同口径，只是限定到单个源 */
data class SiteOutcome(
    val name: String,
    val scanned: Int = 0,
    val newVideos: Int = 0,
    val duplicates: Int = 0,
    val newLines: Int = 0,
    val rejected: Int = 0,
    val failures: List<SiteFailure> = emptyList(),
    /** 这一轮没跑到页数上限就停了吗：null 表示采完了，非 null 表示"还剩内容没拿" */
    val stoppedAtPage: Int? = null,
    /** 源没给出总页数（pagecount<0）：这一轮的完整性要单独打个折 */
    val pageCountUnknown: Boolean = false,
    /**
     * 源不给条目时间（vod_time）：水位线判不了"什么是新的"，增量档收不了手。
     * 这类不按接口自报深度铺（见 PageWindow.headWindow），每轮只重铺头部窗口，深的那一截就是没拿。
     * 与 pageCountUnknown 是两件不同的事，不能共用一条上报通道——一个是"不知道有多少页"，
     * 一个是"知道有多少页但只能重铺头部"。
     */
    val noItemTime: Boolean = false,
    /** 分段续跑要靠它认"这个源已经算过账了"，不能只认源名——源名可以重复、也可以被人改 */
    val siteId: Long = 0L
) {
    val failed: Boolean get() = failures.isNotEmpty()

    /** 整源没跑通：分类表拉不到，或地址根本不合规——一个字节都没进过库 */
    val dead: Boolean
        get() = failures.any { it is SiteFailure.Unreachable || it is SiteFailure.BadAddress }
}

sealed interface SiteFailure {
    /** 连分类表都没拿到：这个源这轮一片都没采到 */
    data class Unreachable(val reason: String) : SiteFailure

    /** 某个分类采到第 page 页断了：其他分类照跑，但这块内容缺了一截 */
    data class Interrupted(val typeId: Int, val page: Int, val reason: String) : SiteFailure

    /** 地址过不了校验：不发请求，也不许把它算成"采过了" */
    data class BadAddress(val reason: String) : SiteFailure
}

enum class CollectVerdict {
    /** 一个启用的源都没配 */
    NO_SOURCE,

    /** 所有源都没跑通：不是"采完了没新东西"，是"没采动" */
    ALL_FAILED,

    /** 有源成了、有源挂了——绝不能按完全成功写补采闸门 */
    PARTIAL,

    ALL_OK
}

object CollectOutcome {

    fun verdict(sites: List<SiteOutcome>): CollectVerdict = when {
        sites.isEmpty() -> CollectVerdict.NO_SOURCE
        sites.all { it.dead } -> CollectVerdict.ALL_FAILED
        sites.any { it.failed } -> CollectVerdict.PARTIAL
        else -> CollectVerdict.ALL_OK
    }

    /** 没跑到头 / 跑法打了折的源：内容还有一截没拿或下轮还得重铺，必须点名，不能算这轮采干净了 */
    fun truncated(sites: List<SiteOutcome>): List<SiteOutcome> =
        sites.filter { it.stoppedAtPage != null || it.pageCountUnknown || it.noItemTime }

    /**
     * 一行结论。全绿返回 null——每轮采集都往日志里刷一句"没问题"是给下一轮排查添噪声。
     * 地址一律不出现（失败原因里可能夹着 URL），只留源名和原因。
     */
    fun summary(sites: List<SiteOutcome>): String? {
        val bad = sites.filter { it.failed }
        val cut = truncated(sites)
        if (bad.isEmpty() && cut.isEmpty()) return null
        val parts = buildList {
            if (bad.isNotEmpty()) add("失败源：${bad.joinToString("、") { site -> site.name + "（" + site.failures.joinToString("；") { f -> describe(f) } + "）" }}")
            if (cut.isNotEmpty()) add("未采完：${cut.joinToString("、") { site -> site.name + "（" + reasons(site) + "）" }}")
        }
        return parts.joinToString(" | ")
    }

    /** 一个源能同时占好几种不完整：逐条列出来，只报第一条会把"没给时间"这种根因盖掉 */
    private fun reasons(site: SiteOutcome): String = buildList {
        if (site.noItemTime) add("源不给条目时间，水位线判不了新内容（只重铺头部窗口）")
        if (site.pageCountUnknown) add("源未给出总页数")
        site.stoppedAtPage?.let { add("第 $it 页收闸，仍有后续页") }
    }.joinToString("；")

    /**
     * 拦停配额用满后照收的那一句。0 条返回 null——与 [summary] 同一口径，全绿的轮次不往日志里添噪声。
     *
     * 这个数是阶段二唯一的坏模型痕迹：出厂阈值下恒为 0，一旦开启拦停而模型文件坏了，
     * 配额会先兜住 200 条、之后每条命中的都直接进片库且不留任何行级标记。
     * 没有这一句，"模型没坏"和"模型坏了但配额刚好兜住"在结果上完全同形。
     */
    fun quotaNote(overQuota: Int): String? =
        if (overQuota <= 0) null else "本轮拦停配额用满，超配额照收 $overQuota 条"

    private fun describe(failure: SiteFailure): String = when (failure) {
        is SiteFailure.Unreachable -> "分类表拉不到：${failure.reason}"
        is SiteFailure.Interrupted -> "第 ${failure.page} 页中断：${failure.reason}"
        is SiteFailure.BadAddress -> "地址不合规：${failure.reason}"
    }
}
