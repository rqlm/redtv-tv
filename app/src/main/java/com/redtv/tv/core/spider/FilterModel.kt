package com.redtv.tv.core.spider

import kotlin.math.exp

/** 一次打分的完整输入：题名必有，简介可为空（空简介自动退回题名通道） */
data class FilterInput(val title: String, val synopsis: String = "")

enum class FilterChannel { TITLE, SYNOPSIS }

/** 一次「疑似非红」的判定：分数、上屏理由（无前缀）、证据来自哪个通道 */
data class FilterSuspect(val score: Double, val reason: String, val channel: FilterChannel)

/**
 * 本地过滤模型：一张自动长出来的加权 n-gram 词表。
 *
 * 它是**统计分类器**，不是会读剧情的模型——判断依据是简介片段；简介不可用时退回题名片段。
 * 所以每一分都能追溯到具体片段（[topReason]），这也正是零误杀
 * 承诺敢写的原因：杀错了能一眼看出被哪个词杀的。
 *
 * 纯 Kotlin（不 import Android）：`:tools:trainer` 编这同一份，训练与推理共用口径。
 */
data class FilterModel(
    val weights: Map<String, Double>,
    val blockThreshold: Double,
    val meta: Map<String, String> = emptyMap()
) {

    /**
     * 只有 **>1.0** 才是关闭。别把这句读成「sigmoid 永远到不了 1」——它到得了：
     * 权重全为正（`Learner.grow` 只收 `weight > 0`，`parse` 也只留 `w > 0`）⇒ `z ≥ 0` ⇒ 分数落在
     * **闭区间 [0.5, 1.0]**，`z` 够大时 `score` 就取到恰好 1.0。
     * 所以 `block_threshold = 1.00` 是「开到底、但仍然会拦停一批」的档位，不是关闭——
     * 出厂值只能落在 1.01 那一侧（1.01 不可达，那一行一定全零）。
     *
     * 满分档在正样本侧和负样本侧各打中几条**随教材漂**，这里一个条数都不写：
     * 曲线逐档的实数由 `FilterModelShippedTest.回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等`
     * 与随包模型、回测报告、教材派生表三处互校钉住，改教材没重训、手改报告、模型被换，都在那里露头。
     */
    val blockingEnabled: Boolean get() = blockThreshold <= MAX_SCORE

    fun z(input: FilterInput): Double = evidenceOf(input).sumOf { weights[it] ?: 0.0 }

    /** 0~1 的「非红置信度」，越大越不像红色主题 */
    fun score(input: FilterInput): Double = 1.0 / (1.0 + exp(-z(input)))

    val hasDescChannel: Boolean
        get() = weights.keys.any { it.startsWith(FilterFeatures.DESC_PREFIX) }

    /** 路由的唯一实现：模型有 d 权重 **且** 简介有效字数 ≥ 30 才走简介，否则题名兜底 */
    fun channelOf(input: FilterInput): FilterChannel = route(input).first

    fun evidenceOf(input: FilterInput): Set<String> = route(input).second

    private fun route(input: FilterInput): Pair<FilterChannel, Set<String>> {
        if (hasDescChannel) {
            val syn = FilterFeatures.synopsisFeatures(input.title, input.synopsis)
            if (syn.effectiveChars >= FilterFeatures.DESC_MIN_CHARS) {
                return FilterChannel.SYNOPSIS to syn.features
            }
        }
        return FilterChannel.TITLE to FilterFeatures.titleFeatures(input.title)
    }

    /** 命中特征里权重最高的一片（去掉 t:/d: 前缀）；页面按证据出自哪条通道写哪条，题名兜底时长这样："因为题名里有『总裁』" */
    fun topReason(input: FilterInput): String? =
        bestOf(evidenceOf(input))?.first?.substringAfter(':')

    private fun bestOf(evidence: Set<String>): Pair<String, Double>? {
        var best: Pair<String, Double>? = null
        for (f in evidence) {
            val w = weights[f] ?: continue
            if (w <= 0.0) continue
            if (best == null || w > best.second) best = f to w
        }
        return best
    }

    /**
     * 阶段一（只标不拒）用：返回「非红置信度」、上屏理由与证据来自哪个通道。
     * 空模型返回 [UNSCORED]——排序时自然落底，页面不挂角标，这一页就等于今天。
     */
    fun suspectOf(input: FilterInput): FilterSuspect {
        if (weights.isEmpty()) return FilterSuspect(UNSCORED, "", FilterChannel.TITLE)
        val (channel, evidence) = route(input)
        val best = bestOf(evidence)
        val s = 1.0 / (1.0 + exp(-evidence.sumOf { weights[it] ?: 0.0 }))
        return FilterSuspect(s, best?.first?.substringAfter(':') ?: "", channel)
    }

    fun blocked(input: FilterInput): Boolean = blockingEnabled && score(input) >= blockThreshold

    /**
     * 入库口的唯一决策点：模型说非红 **且** 本轮配额没用满才拦；
     * 配额用满时照收（[FilterDecision.OVER_QUOTA_COLLECT]），防的是"模型文件坏了 → 几天内静默把片库长片能力清零"。
     */
    fun decide(input: FilterInput, blockedSoFar: Int, quotaPerRound: Int): FilterDecision = when {
        !blocked(input) -> FilterDecision.COLLECT
        blockedSoFar >= quotaPerRound -> FilterDecision.OVER_QUOTA_COLLECT
        else -> FilterDecision.BLOCK
    }

    companion object {

        const val ASSET = "filter_model.txt"

        /** 出厂值：不可达＝阶段二关闭 */
        const val DISABLED_THRESHOLD = 1.01

        const val WEIGHTS_MARKER = "--- weights ---"

        private const val MAX_SCORE = 1.0

        /** score 的下确界（z=0 时的 sigmoid）；阈值取到它以下等于全拦，宁可当关闭 */
        private const val MIN_EXCLUSIVE_THRESHOLD = 0.5

        /**
         * 越界/坏值一律静默回落到关闭：本类纯 Kotlin 且被训练工具共用，不能打 Android 日志；
         * 口径由 [FilterModelThresholdTest] 钉住，坏模型文件的表现就是"阶段二不生效"，不是全拦。
         */
        private fun sanitizeThreshold(raw: String?): Double {
            val v = raw?.toDoubleOrNull() ?: return DISABLED_THRESHOLD
            if (!v.isFinite() || v <= MIN_EXCLUSIVE_THRESHOLD || v > MAX_SCORE) return DISABLED_THRESHOLD
            return v
        }

        /** 「没算」：模型没装/读坏时下发的值。用 -1 不用 0.5，别让空模型演成"算了一半像红" */
        const val UNSCORED = -1.0

        /** 模型文件缺失/损坏时的兜底：分数恒中性、永不拦停，行为等于今天 */
        val EMPTY = FilterModel(emptyMap(), DISABLED_THRESHOLD)

        fun parse(text: String): FilterModel {
            val cut = text.indexOf(WEIGHTS_MARKER)
            require(cut >= 0) { "模型文件缺少权重段（$WEIGHTS_MARKER）" }
            val meta = LinkedHashMap<String, String>()
            text.substring(0, cut).lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .forEach { line ->
                    val eq = line.indexOf('=')
                    if (eq > 0) meta[line.substring(0, eq).trim()] = line.substring(eq + 1).substringBefore('#').trim()
                }
            val weights = LinkedHashMap<String, Double>()
            text.substring(cut + WEIGHTS_MARKER.length).lineSequence().forEach { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) return@forEach
                val tab = t.indexOf('\t')
                if (tab <= 0) return@forEach
                val w = t.substring(tab + 1).substringBefore('#').trim().toDoubleOrNull() ?: return@forEach
                if (w <= 0.0) return@forEach
                val raw = t.substring(0, tab).trim()
                val key = if (raw.startsWith(FilterFeatures.TITLE_PREFIX) ||
                    raw.startsWith(FilterFeatures.DESC_PREFIX)
                ) raw else FilterFeatures.TITLE_PREFIX + raw
                weights[key] = w
            }
            return FilterModel(
                weights = weights,
                blockThreshold = sanitizeThreshold(meta["block_threshold"]),
                meta = meta
            )
        }
    }
}

/** 入库决策的三种落点：正常收 / 拦停（status=0）/ 超配额照收 */
enum class FilterDecision { COLLECT, BLOCK, OVER_QUOTA_COLLECT }
