package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.VideoNormalizer

/**
 * 台账与派生表共用的折叠键：归一化题名 + 清洗后年份。
 * 口径与 `TrainingCorpus.vetoKey` 逐字相同（normTitle + "|" + (cleanYear ?: "")）；
 * 年份非法/缺失记空串，派生表里对应"任意年份"。
 */
fun mergeKey(title: String, year: String?): String =
    VideoNormalizer.normTitle(title) + "|" + (if (year == null) "" else VideoNormalizer.cleanYear(year) ?: "")

data class TitleYearPair(val title: String, val year: String?)

/**
 * 台账里的五种裁决。`purge=true` 的三种当场清退 asset 库并写派生表；
 * `layer` 只有真进教材的两类非空——形态退靠规则闸门，不该进模型分母。
 * wire 串必须与 `TrainingCorpus` 的私有常量逐字一致（那两个是 private，抄在这里由 Task 2 的测试钉住）。
 */
enum class Verdict(val wire: String, val purge: Boolean, val layer: String?) {
    KEEP("keep", false, null),
    NOTRED("notred", true, TrainingCorpus.LAYER_1),
    RED_REJECT("red-reject", true, TrainingCorpus.LAYER_2),
    FORM_REJECT("form-reject", true, null),
    WRONG_WORK("wrong-work", false, null);

    companion object {
        fun fromWire(wire: String): Verdict? = values().firstOrNull { it.wire == wire }
        val NEGATIVES: List<Verdict> = listOf(NOTRED, RED_REJECT, FORM_REJECT)
    }
}

/**
 * 吸收门的最小入参：不让 `ReviewAbsorption` 反向依赖台账解析。
 * `synopsis` 是 Task 7 接进来的第二路证据：层① 的吸收判定要按模型的通道路由算，
 * 只喂题名就会让「模型按简介判成吸收、门按题名判成没学」两边打架。
 */
data class VerdictRow(
    val title: String,
    val year: String?,
    val verdict: Verdict,
    val synopsis: String = ""
)

data class VideoRow(
    val id: String,
    val title: String,
    val year: String?,
    val category: String,
    val typeName: String,
    val sourceName: String,
    val description: String,
    val episodeCount: Int,
    val lineCount: Int,
    val createTime: Long,
    /** deleted=0 且 status=1 */
    val live: Boolean,
    val fromDevice: Boolean
) {
    val key: String get() = mergeKey(title, year)

    /** asset 侧行 id 前缀 `asset:`；没有前缀就是设备库的数字 id */
    val numericId: Long get() = id.substringAfter("asset:").toLong()
}

data class Evidence(val doubanListed: Boolean, val synopsisListed: Boolean, val longTitle: Boolean) {
    /** 两份外部证据都没沾上，或题名长到归一后 ≥12 字：模型只看字面，这两种都得给人看一眼 */
    val gap: Boolean get() = (!doubanListed && !synopsisListed) || longTitle
}

data class Candidate(
    val row: VideoRow,
    val score: Double,
    val reason: String,
    val evidence: Evidence,
    val ruled: Verdict?,
    /** 这一分的证据来自哪一路（简介 / 题名兜底），卡片要显示给人看 */
    val channel: FilterChannel = FilterChannel.TITLE
)
