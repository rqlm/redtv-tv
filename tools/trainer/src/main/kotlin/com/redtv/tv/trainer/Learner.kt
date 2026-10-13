package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer
import kotlin.math.ln

/** 一个 n-gram 片段在教材里的统计结果 */
data class Feature(val fragment: String, val weight: Double, val negHits: Int, val posHits: Int)

data class LearnParams(
    val alpha: Double = 0.5,
    val minSupport: Int = 1,
    val maxFeatures: Int = 1500,
    val holdoutEvery: Int = 5
)

data class Split(val train: List<String>, val hold: List<String>)

/** 阈值 → (误杀正样本数, 拦下负样本数) */
data class CurvePoint(val threshold: Double, val killPos: Int, val catchNeg: Int, val negTotal: Int)

/**
 * 加权词表的生长：`w_f = ln(negRate_f / posRate_f)`，两侧都加拉普拉斯平滑
 * （`(hits + α) / (N + 2α)`）。α 对分子分母同生效，所以未命中的片段拿到的只是一个
 * 固定的负数底，`w <= 0` 一律丢掉——红色侧独有的字永远只会**不加分**，不会加分。
 *
 * 排序口径全确定（权重 → 负命中 → 字典序），同一份教材跑两次必须得到同一份模型。
 */
object Learner {

    fun featuresOf(title: String): Set<String> = FilterFeatures.of(VideoNormalizer.normTitle(title))

    /** 特征字母表：汉字 U+4E00–U+9FFF ∪ ASCII 数字 ∪ ASCII 字母（与 app 侧 `FilterFeaturesTest.isFeatureAlphabet` 同一把尺） */
    private fun isFeatureAlphabet(c: Char): Boolean =
        c in '\u4E00'..'鿿' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'

    /**
     * T1 遗留（`deferred-to-T5`）的测量：题名过 `normTitle` 之后**仍**落在字母表之外的字符。
     * 与 [featuresOf] 同一个归一化口径，所以数出来的就是真会进特征片段的东西；
     * 本任务只测量不拦截，也不改 `normTitle` 的剥离表（那是 app 侧的行为，改它要另立任务）。
     */
    fun outsideFeatureAlphabet(title: String): Set<Char> =
        VideoNormalizer.normTitle(title).filterNot { isFeatureAlphabet(it) }.toSet()

    fun grow(posTitles: List<String>, negTitles: List<String>, p: LearnParams = LearnParams()): List<Feature> {
        val posDf = HashMap<String, Int>()
        val negDf = HashMap<String, Int>()
        posTitles.forEach { t -> featuresOf(t).forEach { f -> posDf[f] = (posDf[f] ?: 0) + 1 } }
        negTitles.forEach { t -> featuresOf(t).forEach { f -> negDf[f] = (negDf[f] ?: 0) + 1 } }
        val n = negTitles.size
        val m = posTitles.size
        val posDen = m + 2 * p.alpha
        val negDen = n + 2 * p.alpha
        return (negDf.keys + posDf.keys).map { f ->
            val negRate = ((negDf[f] ?: 0) + p.alpha) / negDen
            val posRate = ((posDf[f] ?: 0) + p.alpha) / posDen
            Feature(f, ln(negRate / posRate), negDf[f] ?: 0, posDf[f] ?: 0)
        }
            .filter { it.weight > 0.0 && it.negHits + it.posHits >= p.minSupport }
            .sortedWith(compareByDescending<Feature> { it.weight }.thenByDescending { it.negHits }.thenBy { it.fragment })
            .take(p.maxFeatures)
    }

    /** 每 `every` 条留一条进留出集；无随机，切法可复现（层由调用方先分开再各自调） */
    fun splitHoldout(titles: List<String>, every: Int = 5): Split {
        val train = ArrayList<String>()
        val hold = ArrayList<String>()
        titles.forEachIndexed { i, t -> if ((i + 1) % every == 0) hold.add(t) else train.add(t) }
        return Split(train, hold)
    }

    fun curve(model: FilterModel, pos: List<String>, neg: List<String>, thresholds: List<Double>): List<CurvePoint> {
        val posScores = pos.map { model.score(it) }
        val negScores = neg.map { model.score(it) }
        return thresholds.map { th ->
            CurvePoint(
                threshold = th,
                killPos = posScores.count { th <= 1.0 && it >= th },
                catchNeg = negScores.count { th <= 1.0 && it >= th },
                negTotal = neg.size
            )
        }
    }

    /** 写出推理侧 [FilterModel.parse] 能读的原格式；权重保留 4 位小数，够排序也够小 */
    fun render(features: List<Feature>, meta: Map<String, String>): String = buildString {
        append("# redtv MOD-1 本地过滤模型（:tools:trainer:train 生成，勿手改）\n")
        append("# 判断依据只有题名里的字符片段；拦停开关就是 block_threshold 这一行\n")
        meta.forEach { (k, v) -> append(k).append('=').append(v).append('\n') }
        append(FilterModel.WEIGHTS_MARKER).append('\n')
        features.forEach { f ->
            append(f.fragment).append('\t').append(String.format("%.4f", f.weight))
                .append("\t# neg=").append(f.negHits).append(" pos=").append(f.posHits).append('\n')
        }
    }
}
