package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterChannel
import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer
import java.util.Locale
import kotlin.math.ln

/** 一个 n-gram 片段在教材里的统计结果 */
data class Feature(val fragment: String, val weight: Double, val negHits: Int, val posHits: Int)

data class LearnParams(
    val alpha: Double = 0.5,
    val minSupport: Int = 1,
    val maxFeatures: Int = 1500,
    val holdoutEvery: Int = 5
)

data class Split(val train: List<FilterInput>, val hold: List<FilterInput>)

/** 阈值 → (误杀正样本数, 拦下负样本数) */
data class CurvePoint(val threshold: Double, val killPos: Int, val catchNeg: Int, val negTotal: Int)

/**
 * 加权词表的生长：`w_f = ln(negRate_f / posRate_f)`，两侧都加拉普拉斯平滑
 * （`(hits + α) / (N + 2α)`），`w <= 0` 的片段一律丢掉。
 *
 * **「红色侧独有的字只会不加分」这句话是错的，这里如实记下今天真实的性质**：α 给的底数不是恒负，
 * 只在两侧条数接近时才为负。`neg=0,pos=1` 这片的底数是
 * `ln( (α/(n+2α)) / ((1+α)/(m+2α)) )`，α=0.5 时它为负要求 `m < 3n + 2`。
 * 随包教材 m=871、n=196 ⇒ `871 ≥ 3·196+2 = 590`，所以正样本独有片段拿到的是 **+0.3890**，
 * 成批加分进模型（backtest 第 6 节：负命中 0 的片段 99 个，含 `ⅱ不死的` 这类只属于红色侧片单的片段）；
 * 同一份教材上 `pos≥2` 才回到负底。这条性质由 `LearnerTest` 的不对称用例显式钉住，
 * 改公式或改参数就会变红——**是否算规格缺陷归用户裁决，本文件按 spec 的公式原样实现、不做修正**。
 *
 * 排序口径全确定：**量化到渲染口径（4 位小数）的权重** → 负命中降序 → 片段字典序。
 * 量化这一步不是装饰：`(0,1)`、`(1,4)`、`(2,7)`、`(3,10)` 这些片段的权重数学上严格相等
 * （都等于 `ln((α/(n+2α))·((m+2α)/(1+α))` 那一族），但 double 上差 1 ULP，
 * 直接按原值比会让尾数决定截断段里谁活下来——换 JDK、换 libm 就洗牌。
 * 量化后同权即严格相等，次序由文档里的 tie-break 决定，同一份教材跑两次必须得到同一份模型。
 */
object Learner {

    /** 通道显式的特征提取：训练侧不做路由（路由依赖权重表，那是推理侧的事） */
    fun featuresOf(input: FilterInput, channel: FilterChannel): Set<String> = when (channel) {
        FilterChannel.TITLE -> FilterFeatures.titleFeatures(input.title)
        FilterChannel.SYNOPSIS -> {
            require(input.synopsis.isNotBlank()) { "简介通道的输入没有简介：${input.title}" }
            FilterFeatures.synopsisFeatures(input.title, input.synopsis).features
        }
    }

    /**
     * 测量尺（**不是被强制的契约**）：汉字 U+4E00–U+9FFF ∪ ASCII 数字 ∪ ASCII 字母，
     * 与 app 侧 `FilterFeaturesTest.isFeatureAlphabet` 逐位一致、各自硬编码一份。
     * 注意 `FilterFeatures.of` 本身**不做任何字母表过滤**，特征域只由 `normTitle` 的剥离表决定；
     * 今天那张表漏了 `ⅱ`(U+2171)，所以模型里真有含 `ⅱ` 的片段。本尺只测量泄漏面，不拦任何东西。
     */
    private fun isFeatureAlphabet(c: Char): Boolean =
        c in '\u4E00'..'鿿' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'

    /**
     * T1 遗留（`deferred-to-T5`）的测量：题名过 `normTitle` 之后**仍**落在字母表之外的字符。
     * 与 [featuresOf] 的题名通道同一个归一化口径，所以数出来的就是真会进特征片段的东西；
     * 本任务只测量不拦截，也不改 `normTitle` 的剥离表（那是 app 侧的行为，改它要另立任务）。
     */
    fun outsideFeatureAlphabet(title: String): Set<Char> =
        VideoNormalizer.normTitle(title).filterNot { isFeatureAlphabet(it) }.toSet()

    fun grow(
        pos: List<FilterInput>,
        neg: List<FilterInput>,
        params: LearnParams = LearnParams(),
        channel: FilterChannel = FilterChannel.TITLE,
        maxFeatures: Int = params.maxFeatures
    ): List<Feature> {
        val posDf = HashMap<String, Int>()
        val negDf = HashMap<String, Int>()
        pos.forEach { t -> featuresOf(t, channel).forEach { f -> posDf[f] = (posDf[f] ?: 0) + 1 } }
        neg.forEach { t -> featuresOf(t, channel).forEach { f -> negDf[f] = (negDf[f] ?: 0) + 1 } }
        val n = neg.size
        val m = pos.size
        val posDen = m + 2 * params.alpha
        val negDen = n + 2 * params.alpha
        return (negDf.keys + posDf.keys).map { f ->
            val negRate = ((negDf[f] ?: 0) + params.alpha) / negDen
            val posRate = ((posDf[f] ?: 0) + params.alpha) / posDen
            Feature(f, ln(negRate / posRate), negDf[f] ?: 0, posDf[f] ?: 0)
        }
            .filter { it.weight > 0.0 && it.negHits + it.posHits >= params.minSupport }
            .sortedWith(
                compareByDescending<Feature> { quantizeForRanking(it.weight) }
                    .thenByDescending { it.negHits }.thenBy { it.fragment }
            )
            .take(maxFeatures)
    }

    /** 每 `every` 条留一条进留出集；无随机，切法可复现（层由调用方先分开再各自调） */
    fun splitHoldout(inputs: List<FilterInput>, every: Int = 5): Split {
        val train = ArrayList<FilterInput>()
        val hold = ArrayList<FilterInput>()
        inputs.forEachIndexed { i, t -> if ((i + 1) % every == 0) hold.add(t) else train.add(t) }
        return Split(train, hold)
    }

    fun curve(model: FilterModel, pos: List<FilterInput>, neg: List<FilterInput>, thresholds: List<Double>): List<CurvePoint> {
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

    /**
     * 写出推理侧 [FilterModel.parse] 能读的原格式；权重保留 4 位小数，够排序也够小。
     *
     * 两件事必须钉住，否则失败模式是**静默出货一个空模型**：
     * - 小数分隔符固定成点号，**不跟 JVM 默认 Locale**。逗号 Locale 下 `%.4f` 会写出 `1,6094`，
     *   `parse` 的 `toDoubleOrNull()` 认不出来就整行跳过（`FilterModel` 那边只认 `w > 0.0`），
     *   权重段直接空掉，而出货闸门只看 `block_threshold`——照样"合格"。
     * - 片段本身必须能被 `parse` 读回：以 `#` 开头会被当注释丢掉，含制表/换行会把一行截成两半
     *   或截掉 key。这两种都是静默丢片，所以这里当场 `require` 拒绝。
     */
    fun render(features: List<Feature>, meta: Map<String, String>): String = buildString {
        append("# redtv MOD-1 本地过滤模型（:tools:trainer:train 生成，勿手改）\n")
        append("# 判断依据是片段：简介为主、题名兜底，走哪一路由由推理侧按有效字数决定；拦停开关就是 block_threshold 这一行\n")
        meta.forEach { (k, v) -> append(k).append('=').append(v).append('\n') }
        append(FilterModel.WEIGHTS_MARKER).append('\n')
        features.forEach { f ->
            require(f.fragment.isNotEmpty() && !f.fragment.startsWith("#") &&
                !f.fragment.contains('\t') && !f.fragment.contains('\n') && !f.fragment.contains('\r')) {
                "片段「${f.fragment.escapeForMessage()}」写出去也读不回来（空串/以 # 开头/含制表或换行）"
            }
            append(f.fragment).append('\t').append(String.format(Locale.US, "%.4f", f.weight))
                .append("\t# neg=").append(f.negHits).append(" pos=").append(f.posHits).append('\n')
        }
    }

    /** 排序主键：量化到 [render] 的 4 位小数口径（Locale 钉死），同权在此严格相等 */
    private fun quantizeForRanking(weight: Double): Double =
        String.format(Locale.US, "%.4f", weight).toDouble()

    /** 报错信息里把不可见字符显形，别让「含一个制表符」变成一条读不懂的日志 */
    private fun String.escapeForMessage(): String =
        replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")
}
