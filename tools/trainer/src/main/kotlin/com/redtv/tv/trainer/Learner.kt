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
 * （`(hits + α) / (N + 2α)`），`w <= 0` 的片段一律丢掉；**再加一条资格闸 `negHits >= 1`**
 * （用户裁定 B，2026-10-28，两个通道同一条件）：权重为正、support 也够、但在负样本里一次都没出现的
 * 片段**不进词表**，只进 [GrowResult.gatedOut] 让报告 §6 数得出来。
 *
 * 这道闸挡的是**公式的一条性质**，不是对公式的修正：α 给的底数不是恒负，只在两侧条数接近时才为负。
 * `neg=0,pos=1` 这片的底数是 `ln( (α/(n+2α)) / ((1+α)/(m+2α)) )`，α=0.5 时它为负要求 `m < 3n + 2`。
 * 现教材 m=857、n=194 ⇒ `857 ≥ 3·194+2 = 584`，所以正样本独有片段拿到的**仍是正权重**
 * （v2 随包模型里 33 片这样的 `t:` 片段各 +0.3830，`LearnerTest` 的不对称用例继续断言 `weight > 0.0`）。
 * 落地的只是词表资格：一条「只在红色片单出现」的片段就是**题名指纹**，命中即加分，与
 * 「模型不能以影视名称作为过滤依据」这条硬约束相冲——2026-10-28 用户裁定它不可接受，
 * 于是训练侧加闸把它挡在词表外（`d:` 通道同一道闸，今天 0 片落在 neg=0 档，加闸后仍 0 片）。
 *
 * 排序口径全确定：**量化到渲染口径（4 位小数）的权重** → 负命中降序 → 片段字典序。
 * 量化这一步不是装饰：资格闸放行后仍留在词表候选里的 `(1,4)`、`(2,7)`、`(3,10)` 这些片段
 * （`(neg+α)/(pos+α)` 同为 1/3 的那一族，`ln((α/(n+2α))·((m+2α)/(1+α))` 一族同值）权重数学上严格相等，
 * 但 double 上差 1 ULP，直接按原值比会让尾数决定截断段里谁活下来——换 JDK、换 libm 就洗牌。
 * （同族的 `(0,1)` 片今天拿的也是这个值，只是被 `negHits >= 1` 挡在外面，轮不到它参与截断次序。）
 * 量化后同权即严格相等，次序由文档里的 tie-break 决定，同一份教材跑两次必须得到同一份模型。
 */
object Learner {

    /**
     * 一次生长的读数（[growWithStats] 的出口，全部从同一份 DF 统计派生，报告只印不算）：
     * - `features`：**进词表**的片段（闸门之后、截断之后的那一份）。
     * - `gatedOut`：权重为正、support 也够、却被 `negHits ≥ 1` 资格闸挡在词表外的**全部**候选。
     *   这条是裁定 B（2026-10-28）要求的可见性出口——不加闸时它们的权重仍按 α 平滑公式为正。
     * - `gatedOutWouldEnter`：`gatedOut` 里按同一排序**本会落进 `maxFeatures` 名额**的那一段，
     *   即「没有这道闸就会真的出货进模型的片数」。两个数都要报：前者说明闸门挡了多少长尾，
     *   后者才是用户裁定 B 点名那批题名指纹的量级（v2 随包模型里是 33 片，全部在 `t:` 通道）。
     */
    data class GrowResult(
        val features: List<Feature>,
        val gatedOut: List<Feature>,
        val gatedOutWouldEnter: List<Feature>
    )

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
    ): List<Feature> = growWithStats(pos, neg, params, channel, maxFeatures).features

    fun growWithStats(
        pos: List<FilterInput>,
        neg: List<FilterInput>,
        params: LearnParams = LearnParams(),
        channel: FilterChannel = FilterChannel.TITLE,
        maxFeatures: Int = params.maxFeatures
    ): GrowResult {
        val posDf = HashMap<String, Int>()
        val negDf = HashMap<String, Int>()
        pos.forEach { t -> featuresOf(t, channel).forEach { f -> posDf[f] = (posDf[f] ?: 0) + 1 } }
        neg.forEach { t -> featuresOf(t, channel).forEach { f -> negDf[f] = (negDf[f] ?: 0) + 1 } }
        val n = neg.size
        val m = pos.size
        val posDen = m + 2 * params.alpha
        val negDen = n + 2 * params.alpha
        val supported = (negDf.keys + posDf.keys).map { f ->
            val negRate = ((negDf[f] ?: 0) + params.alpha) / negDen
            val posRate = ((posDf[f] ?: 0) + params.alpha) / posDen
            Feature(f, ln(negRate / posRate), negDf[f] ?: 0, posDf[f] ?: 0)
        }
            .filter { it.weight > 0.0 && it.negHits + it.posHits >= params.minSupport }
            .sortedWith(
                compareByDescending<Feature> { quantizeForRanking(it.weight) }
                    .thenByDescending { it.negHits }.thenBy { it.fragment }
            )
        // 用户裁定 B（2026-10-28）的资格闸：neg=0 的候选一片不进词表，但**保留在 gatedOut 里可数**
        // （两通道同一条条件；截断发生在闸门之后，被挡的片子不占 maxFeatures 的坑）
        // wouldEnter = 没有这道闸就会占住出货名额的那一段：先按同一排序取前 maxFeatures，再挑被挡的，
        // 所以它是「真实量级」而不是随手写的数（v2 随包模型里 t 通道正是 33 片，§6 就印这个数）。
        val (vocab, gatedOut) = supported.partition { it.negHits >= 1 }
        val wouldEnter = supported.take(maxFeatures).filter { it.negHits == 0 }
        return GrowResult(vocab.take(maxFeatures), gatedOut, wouldEnter)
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
