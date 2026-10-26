package com.redtv.tv.core.spider

import kotlin.math.exp

/**
 * 本地过滤模型：一张自动长出来的加权 n-gram 词表。
 *
 * 它是**统计分类器**，不是会读剧情的模型——判断依据只有"题名里出现了哪些在历史裁决里
 * 更常跟着非红片的字"。所以每一分都能追溯到具体片段（[topReason]），这也正是零误杀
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
     * 只有 **>1.0** 才是关闭。别把这句读成"sigmoid 永远到不了 1"——它到得了：
     * 权重全为正（`Learner.grow` 只收 `weight > 0`，`parse` 也只留 `w > 0`）⇒ `z ≥ 0` ⇒ 分数落在
     * **闭区间 [0.5, 1.0]**，`z` 够大时 `score` 就取到恰好 1.0
     * （随包这一版在出包门名单上有 2 部题名打到满分，占 4 行，见 `FilterModelShippedTest`）。
     * 所以 `block_threshold = 1.00` 是"开到底但仍然会拦停那 2 部该留的"，不是关闭——
     * 出厂值只能落在 1.01 那一侧。
     */
    val blockingEnabled: Boolean get() = blockThreshold <= MAX_SCORE

    fun z(title: String): Double {
        var sum = 0.0
        for (f in FilterFeatures.of(VideoNormalizer.normTitle(title))) sum += weights[f] ?: 0.0
        return sum
    }

    /** 0~1 的「非红置信度」，越大越不像红色主题 */
    fun score(title: String): Double = 1.0 / (1.0 + exp(-z(title)))

    /** 命中特征里权重最高的一片，页面直接写"因为题名里有『总裁』" */
    fun topReason(title: String): String? {
        var best: String? = null
        var bestW = 0.0
        for (f in FilterFeatures.of(VideoNormalizer.normTitle(title))) {
            val w = weights[f] ?: continue
            if (w > bestW) { bestW = w; best = f }
        }
        return best
    }

    /**
     * 阶段一（只标不拒）用：返回「非红置信度」与「题名里最像非红的那一片」。
     * 空模型返回 [UNSCORED]——排序时自然落底，页面不挂角标，这一页就等于今天。
     */
    fun suspectOf(title: String): Pair<Double, String> =
        if (weights.isEmpty()) UNSCORED to "" else score(title) to (topReason(title) ?: "")

    fun blocked(title: String): Boolean = blockingEnabled && score(title) >= blockThreshold

    /**
     * 入库口的唯一决策点：模型说非红 **且** 本轮配额没用满才拦；
     * 配额用满时照收（[FilterDecision.OVER_QUOTA_COLLECT]），防的是"模型文件坏了 → 几天内静默把片库长片能力清零"。
     */
    fun decide(title: String, blockedSoFar: Int, quotaPerRound: Int): FilterDecision = when {
        !blocked(title) -> FilterDecision.COLLECT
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
                if (w > 0.0) weights[t.substring(0, tab).trim()] = w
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
