package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterChannel
import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import java.io.File
import java.util.Locale

/**
 * MOD-1 重训入口。**显式动作**：`bash ./gradlew --offline :tools:trainer:train`。
 *
 * 出厂阈值恒为 [FilterModel.DISABLED_THRESHOLD]（不可达＝阶段二关闭），本文件不改任何线上行为；
 * 层② 进不进教材不在这里拍板——数字都写进回测报告，放行线由用户在同一张表上画。
 *
 * **落盘顺序是硬口径**：三件工件（派生表 / 随包模型 / 回测报告）在全部校验通过之前一个字节都不写。
 * "与上一版差异"那一段会 `FilterModel.parse(previous)` 读盘上的旧资产，旧文件被手改过就当场抛
 * （[previousDiffSection]）——那必须发生在写盘之前，否则仓库会停在"模型已被覆盖、报告没生成"的半写状态。
 *
 * **人类裁决不写在这条链路上**：`backtest.md` 每次 `train` 都被整体重写，放行线与裁决正文住在同目录
 * [PATH_RULINGS]（手维护，`train` 从不碰它），报告第 8 节只留一句指路。
 */
/**
 * 一次重训的全部产物。**不落盘**：落盘是 [main] 的事，这里只负责把东西算出来并自检通过。
 *
 * 抽出来是为了让"随包模型 == 当前教材现场重训的产物"这条判据能被单测走到
 * （`ShippedModelFreshnessTest`）——它比任何写死的指纹都硬：教材变了而没重训、手改模型、
 * 派生表与模型不同源，三种坏法它一种都放不过。
 */
internal class TrainOutcome(
    val corpus: Corpus,
    val shipped: List<Feature>,
    val model: FilterModel,
    val oosModel: FilterModel,
    val text: String,
    val report: String,
    val holdPos: List<FilterInput>,
    val holdNeg: List<FilterInput>
) {
    val bytes: ByteArray get() = text.toByteArray(Charsets.UTF_8)
    val digest: String get() = md5(bytes)
    val size: Int get() = bytes.size
}

/**
 * 跑一次重训：装配教材 → 长权重 → 渲染 → **校验** → 出报告。**一个字节都不写盘**。
 *
 * [previous] 是盘上现有的模型文本（首版时传 null），只用来在报告第 7 节印差异；
 * 它**不影响**模型文本本身——所以 `runTraining(..., null)` 产出的模型与真实 `train` 写出的模型逐字节相同，
 * 「随包模型 == 现场重训产物」这条判据才立得住。
 */
internal fun runTraining(previous: String?): TrainOutcome {
    val corpus = TrainingCorpus.build()
    val pos = corpus.positives.map { FilterInput(it.title, it.synopsis) }
    val neg = corpus.negatives.map { FilterInput(it.title, it.synopsis) }
    val params = LearnParams()

    // 两个通道共用同一份留出划分：按**行**切，正负各切一次，再按通道过滤
    // （featuresOf 的 SYNOPSIS 分支 require 简介非空，所以喂 d 之前必须先滤掉空简介）
    val posSplit = Learner.splitHoldout(pos, params.holdoutEvery)
    val negSplits = corpus.negatives.groupBy { it.layer }
        .mapValues { (_, rows) ->
            Learner.splitHoldout(rows.map { FilterInput(it.title, it.synopsis) }, params.holdoutEvery)
        }
    val trainNeg = negSplits.values.flatMap { it.train }
    val holdNeg = negSplits.values.flatMap { it.hold }

    val posDesc = pos.filter { it.synopsis.isNotBlank() }
    val negDesc = neg.filter { it.synopsis.isNotBlank() }

    // grow 产出的 fragment 已带通道前缀（t:/d:），这里不再手工拼
    // 走 growWithStats 而不是 grow：用户裁定 B（2026-10-28）的资格闸把 neg=0 候选挡在词表外，
    // 被挡掉的那一份必须在报告 §6 数得出来（DF 统计只在这里算一次，报告不另数一遍）
    val tGrow = Learner.growWithStats(pos, neg, params, FilterChannel.TITLE, params.maxFeatures)
    val dGrow = Learner.growWithStats(posDesc, negDesc, params, FilterChannel.SYNOPSIS, D_MAX_FEATURES)
    val tFeatures = tGrow.features
    val dFeatures = dGrow.features
    val shipped = tFeatures + dFeatures
    val tCount = tFeatures.size
    val dCount = dFeatures.size

    val oosT = Learner.grow(posSplit.train, trainNeg, params, FilterChannel.TITLE, params.maxFeatures)
    val oosD = Learner.grow(
        posSplit.train.filter { it.synopsis.isNotBlank() },
        trainNeg.filter { it.synopsis.isNotBlank() },
        params, FilterChannel.SYNOPSIS, D_MAX_FEATURES
    )
    val oos = oosT + oosD

    val meta = linkedMapOf(
        "model_version" to "2",
        "feature_domain" to "title_ngram+desc_ngram",
        "feature_sizes" to "2,3,4",
        "laplace_alpha" to params.alpha.toString(),
        "min_support" to params.minSupport.toString(),
        "max_features" to params.maxFeatures.toString(),
        "d_max_features" to D_MAX_FEATURES.toString(),
        "holdout" to "每${params.holdoutEvery}留1（两通道共用同一划分）",
        "textbook" to "层②不进教材；${corpus.excludedPos} 部豆瓣已核实非红从正样本剔除",
        "pos_count" to pos.size.toString(),
        "neg1_count" to corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 }.toString(),
        "neg2_count" to corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 }.toString(),
        "neg2_excluded" to corpus.excludedNeg2.toString(),
        "excluded_pos_count" to corpus.excludedPos.toString(),
        "d_pos_count" to posDesc.size.toString(),
        "d_neg_count" to negDesc.size.toString(),
        // 裁定 B（2026-10-28）的可见性读数：权重为正、support 也够，却被 neg≥1 资格闸挡在词表外的候选数
        // （报告 §6 只从这里印，不在第二处重算）。两个数：全部被挡的长尾 + 没有这道闸就会占出货名额的那一段
        "neg0_gated_out_t" to tGrow.gatedOut.size.toString(),
        "neg0_gated_out_d" to dGrow.gatedOut.size.toString(),
        "neg0_would_enter_t" to tGrow.gatedOutWouldEnter.size.toString(),
        "neg0_would_enter_d" to dGrow.gatedOutWouldEnter.size.toString(),
        "desc_max_chars" to FilterFeatures.DESC_MAX_CHARS.toString(),
        "desc_min_chars" to FilterFeatures.DESC_MIN_CHARS.toString(),
        "t_feature_count" to tCount.toString(),
        "d_feature_count" to dCount.toString(),
        "feature_count" to shipped.size.toString(),
        "block_threshold" to FilterModel.DISABLED_THRESHOLD.toString(),
        "normalizer" to "VideoNormalizer.normTitle（与 app 同一份源）"
    )
    val text = Learner.render(shipped, meta)
    val bytes = text.toByteArray(Charsets.UTF_8)

    // ===================== 校验段：任何一条不过，磁盘上一个字节都不动 =====================
    check(bytes.size <= MAX_MODEL_BYTES) {
        "模型 ${bytes.size} B 超出预算 ${MAX_MODEL_BYTES} B：" +
            "把 D_MAX_FEATURES 按 100 递减后重跑，并把最终值写回 spec §5.6；不许放宽预算"
    }
    val model = validateShipped(text, shipped.size)
    val oosModel = FilterModel(oos.associate { it.fragment to it.weight }, FilterModel.DISABLED_THRESHOLD)

    val report = buildReport(
        corpus = corpus, shippedModel = model, shipped = shipped, oosModel = oosModel,
        holdPos = posSplit.hold, holdNeg = holdNeg, size = bytes.size,
        digest = md5(bytes), previous = previous, tCount = tCount, dCount = dCount
    )
    return TrainOutcome(
        corpus = corpus, shipped = shipped, model = model, oosModel = oosModel,
        text = text, report = report, holdPos = posSplit.hold, holdNeg = holdNeg
    )
}

/**
 * 简介通道的预算。1500+2000 按 30.7 B/片是 ≈105 KiB 的上界（两通道各自 take(n) 吃满即最大体积），
 * 距 128 KiB 预算约 23 KiB。超预算按 100 递减，不允许放宽硬门。
 */
internal const val D_MAX_FEATURES = 2000

fun main(args: Array<String>) {
    val asset = File(PATH_MODEL)
    val previous = if (asset.isFile) asset.readText(Charsets.UTF_8) else null
    val out = runTraining(previous)

    // ===================== 写盘段：内容全部成形并自检通过之后才落 =====================
    File(PATH_CORPUS).apply { parentFile?.mkdirs() }.writeText(TrainingCorpus.toTsv(out.corpus), Charsets.UTF_8)
    asset.apply { parentFile?.mkdirs() }.writeText(out.text, Charsets.UTF_8)
    File(PATH_REPORT).apply { parentFile?.mkdirs() }.writeText(out.report, Charsets.UTF_8)

    println("textbook=双通道 pos=${out.corpus.positives.size} neg=${out.corpus.negatives.size} features=${out.shipped.size}")
    println("model=$PATH_MODEL bytes=${out.size} md5=${out.digest}")
    println("channels t=${out.shipped.count { it.fragment.startsWith(FilterFeatures.TITLE_PREFIX) }} d=${out.shipped.count { it.fragment.startsWith(FilterFeatures.DESC_PREFIX) }}")
    println("corpus=$PATH_CORPUS")
    val vetoReport = TrainingCorpus.keepVetoHitReport()
    val vetoHits = vetoReport.filter { it.second > 0 }
    println("keep-veto keeps=${vetoReport.size} purgeHits=${vetoHits.size}")
    for ((ruling, hits) in vetoHits) {
        println("keep-veto 命中：${ruling.title}|${ruling.year} 撤销 #purges 同名同年负样本 ${hits} 行")
    }
    if (vetoHits.isEmpty()) {
        println("keep-veto 一条都没命中：机制本轮空转，先核对 keep 的题名与年份")
    }
    println("report=$PATH_REPORT")
}

private const val PATH_CORPUS = TrainingCorpus.PATH_OUT
internal const val PATH_REPORT = "docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md"

/** 手维护的裁决文件：本文件生成的报告只引用它、绝不写它 */
private const val PATH_RULINGS = "docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md"
private const val MAX_MODEL_BYTES = 128 * 1024

private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun f4(v: Double): String = String.format(Locale.US, "%.4f", v)
private fun pct1(v: Double): String = String.format(Locale.US, "%.1f%%", v)
private fun pct2(v: Double): String = String.format(Locale.US, "%.2f%%", v)
private fun codepoint(c: Char): String = String.format(Locale.US, "`%s`(U+%04X)", c, c.code)

/**
 * 出货闸门：写出的文本必须能被推理侧**原样读回**，不是只看阈值行对得上。
 * `FilterModel.parse` 对认不出的权重行是整行静默跳过（`toDoubleOrNull()` 为 null 就 `return@forEach`），
 * 所以只查 `block_threshold` 的闸门会放着一个"0 片权重"的空模型出货——这里补一条行数核对。
 * 逗号小数点的默认 Locale 就是这条闸门存在的原因（`Learner.render` 已钉死，这里是第二道）。
 */
internal fun validateShipped(text: String, featureCount: Int): FilterModel {
    val model = FilterModel.parse(text)
    check(model.blockThreshold == FilterModel.DISABLED_THRESHOLD && !model.blockingEnabled) {
        "写出的模型竟然可达阈值：拒绝交出货"
    }
    check(model.weights.size == featureCount) {
        "写出 $featureCount 片，推理侧只读回 ${model.weights.size} 片" +
            "（小数分隔符或片段格式不对，parse 会整行静默跳过）：拒绝交出货"
    }
    // 权重键必须带通道前缀。`parse` 会给无前缀的旧键自动补 `t:`，所以这条更多是防御：
    // 一旦写出侧漏了前缀（既非 t: 也非 d: 的怪键），这里当场拒绝，而不是让推理侧静默归类。
    val stray = model.weights.keys.filterNot {
        it.startsWith(FilterFeatures.TITLE_PREFIX) || it.startsWith(FilterFeatures.DESC_PREFIX)
    }
    check(stray.isEmpty()) { "写出的权重键没有通道前缀：${stray.take(10)}：拒绝交出货" }
    return model
}

/**
 * 报告第 7 节"与上一版差异"那一段，单独抽出来是为了能被单测走到（它此前从未执行过：
 * 每次生成报告时资产都不在盘上，走的一直是"首版"分支）。
 *
 * 它会 `FilterModel.parse(previous)` 读盘上的旧资产：上一版被手改过、缺权重段就当场抛
 * `IllegalArgumentException`——**这是设计行为**，也正因为它会抛，调用点必须在任何写盘之前。
 */
internal fun previousDiffSection(previous: String?, shipped: FilterModel): String = buildString {
    if (previous == null) {
        append("- 与上一版差异：**首版**，无上一版可比\n")
        return@buildString
    }
    val old = FilterModel.parse(previous)
    // 按**完整片段名**（带 t:/d: 前缀）做差集：旧版侧 `parse` 已给无前缀键补过 `t:`，这里不再手工映射。
    // 若像旧口径那样两侧都 substringAfter(':')，`t:上海` 与 `d:上海` 会被并成一片，§7 差异段系统性低估。
    val added = shipped.weights.keys - old.weights.keys
    val removed = old.weights.keys - shipped.weights.keys
    val addedT = added.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }
    val removedT = removed.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }
    append("- 与上一版差异：旧 md5 `${md5(previous.toByteArray(Charsets.UTF_8))}`，")
    append("新增 ${added.size} 片（t $addedT / d ${added.size - addedT}），")
    append("移除 ${removed.size} 片（t $removedT / d ${removed.size - removedT}），")
    append("阈值 ${old.blockThreshold} → ${shipped.blockThreshold}\n")
    if (added.isNotEmpty()) append("  - 新增：${added.take(30).joinToString("、")}\n")
    if (removed.isNotEmpty()) append("  - 移除：${removed.take(30).joinToString("、")}\n")
}

/**
 * 可达阈值 0.50~1.00 步长 0.01，**含满分档**：权重全为正 ⇒ 分数下界就是 0.5，
 * 而 sigmoid 取得到恰好 1.0 ⇒ 1.00 是个真会拦停的档位，不是「关到最大」。
 * 满分档两侧各打中几条**随教材漂**，本注释不写条数（写死过一次，换一代教材就过期一次）：
 * 本表这一行的「误杀」由 [Learner.curve] 现算，出包门名单那一路由 app 侧
 * `FilterModelShippedTest.回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等` 逐档核。
 * 两个读数都得看得见，人才核对着得，所以这一行不许从曲线上省掉。
 * 出厂 1.01 是唯一不可达的一行（它一定全零），只在第 2 节出现一次。
 */
internal val reachable: List<Double> = (50..100).map { it / 100.0 }
internal fun thresholds(): List<Double> = reachable + FilterModel.DISABLED_THRESHOLD

internal fun buildReport(
    corpus: Corpus,
    shippedModel: FilterModel,
    shipped: List<Feature>,
    oosModel: FilterModel,
    holdPos: List<FilterInput>,
    holdNeg: List<FilterInput>,
    size: Int,
    digest: String,
    previous: String?,
    tCount: Int,
    dCount: Int
): String = buildString {
    append("# MOD-1 回测报告（2026-10-13）\n\n")
    append("> 由 `bash ./gradlew --offline :tools:trainer:train` 生成，**每次整体重写**：教材改动先改两份裁决源再重跑。\n")
    append("> 放行线由用户在本表的「误杀」列必须为 0 的前提下画，\n")
    append("> 但**裁决正文写在 `$PATH_RULINGS`**——这一行字本身也会被下一次重训抹掉。\n\n")

    append("## 1. 教材规模\n\n")
    append("| 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |\n|---|---|---|---|\n")
    append("| 正 | 预置库活条目 | ${corpus.positives.size} | ${corpus.positives.sumOf { it.rows }} |\n")
    listOf(TrainingCorpus.LAYER_1 to "① 内容非红", TrainingCorpus.LAYER_2 to "② 红而用户不收").forEach { (layer, name) ->
        val rows = corpus.negatives.filter { it.layer == layer }
        append("| 负 | $name | ${rows.size} | ${rows.sumOf { it.rows }} |\n")
    }
    append("\n本次教材：**双通道（题名 + 简介），层② 已退出**。")
    append("\n\n**剔除正样本（豆瓣已核实非红，不进教材也不进负样本）${corpus.excludedPos} 行**：")
    append(TrainingCorpus.EXCLUDED_POSITIVES.joinToString("、") { "${it.first}(${it.second})" })
    append("。层② 退出教材：**${corpus.excludedNeg2} 条**。")
    append("d 通道覆盖：正 **${corpus.positives.count { it.synopsis.isNotBlank() }}** / 负 **${corpus.negatives.count { it.synopsis.isNotBlank() }}**。")
    append("原始活行 ${corpus.liveTitles + corpus.excludedPos} = 剔除 ${corpus.excludedPos} + 折叠输入 ${corpus.liveTitles}。")
    append("冲突剔除 ${corpus.conflicts.size} 条")
    if (corpus.conflicts.isNotEmpty()) append("：${corpus.conflicts.joinToString("、")}")
    append("。\n\n")

    append("## 2. 阈值曲线（随包全量模型，按推理同一路由打分）\n\n| 阈值 | 误杀正样本 | 拦下负样本 | 负样本拦下率 |\n|---|---|---|---|\n")
    val pos = corpus.positives.map { FilterInput(it.title, it.synopsis) }
    val neg = corpus.negatives.map { FilterInput(it.title, it.synopsis) }
    val n1 = corpus.negatives.filter { it.layer == TrainingCorpus.LAYER_1 }
        .map { FilterInput(it.title, it.synopsis) }
    Learner.curve(shippedModel, pos, neg, thresholds()).forEach { p ->
        val th = if (p.threshold > 1.0) "1.01（出厂＝关闭）" else f2(p.threshold)
        append("| $th | ${p.killPos} | ${p.catchNeg}/${p.negTotal} | ")
        append(pct1(100.0 * p.catchNeg / p.negTotal)).append(" |\n")
    }

    // G0 退化诊断读这张表：活条目"恰好 1.00"（满分饱和退化）与"恰好 0.50"（零信号退化）两档各占多少
    append("\n分数分布（活条目 ${corpus.liveRows.size} / 层① ${n1.size}）：\n\n")
    append("| 样本 | 恰好 0.50 | (0.50,0.75) | [0.75,0.90) | [0.90,1.00) | 恰好 1.00 |\n|---|---|---|---|---|---|\n")
    fun bucketOf(s: Double): Int = when {
        s <= 0.5 -> 0
        s < 0.75 -> 1
        s < 0.90 -> 2
        s < 1.0 -> 3
        else -> 4
    }
    listOf(
        "活条目" to corpus.liveRows.map { FilterInput(it.title, it.description) },
        "层①" to n1
    ).forEach { (name, inputs) ->
        val c = IntArray(5)
        inputs.forEach { c[bucketOf(shippedModel.score(it))]++ }
        append("| $name | ${c[0]} | ${c[1]} | ${c[2]} | ${c[3]} | ${c[4]} |\n")
    }

    append("\n## 3. 通道路由与教材覆盖\n\n")
    val posD = corpus.positives.count { it.synopsis.isNotBlank() }
    val negD = corpus.negatives.count { it.synopsis.isNotBlank() }
    append("| 集合 | 走简介通道 | 走题名通道 |\n|---|---|---|\n")
    val posDChan = corpus.positives.count { shippedModel.channelOf(FilterInput(it.title, it.synopsis)) == FilterChannel.SYNOPSIS }
    append("| 教材正样本 | $posDChan | ${corpus.positives.size - posDChan} |\n")
    val negDChan = corpus.negatives.count { shippedModel.channelOf(FilterInput(it.title, it.synopsis)) == FilterChannel.SYNOPSIS }
    append("| 教材层① | $negDChan | ${corpus.negatives.size - negDChan} |\n")
    val liveInputs = corpus.liveRows.map { FilterInput(it.title, it.description) }
    val liveD = liveInputs.count { shippedModel.channelOf(it) == FilterChannel.SYNOPSIS }
    append("| 活条目 ${liveInputs.size} | $liveD | ${liveInputs.size - liveD} |\n")
    append("\nd 通道教材覆盖：正 $posD / 负 $negD（纳入判据＝简介非空；路由判据＝有效字数 ≥ ${FilterFeatures.DESC_MIN_CHARS}）。\n")
    // 用户裁定 A（2026-10-28）：两把尺不同（纳入用「简介非空」、路由用「有效字数 ≥ DESC_MIN_CHARS」），
    // 差额 = 纳入数 − 实际走 d 数，必须**如实印出来**而不是靠改尺消化。数字全部现算：
    // posD/negD 就是写进 meta 的 d_pos_count/d_neg_count，posDChan/negDChan 是同一份模型的实际路由计数，
    // 三处由 GeneratedHygiene 跨件互校，任何一处手改都会当场对不上。
    val shortPos = posD - posDChan
    val shortNeg1 = negD - negDChan
    append("- 纳入 d 训练但路由不达标（有效字数 < ${FilterFeatures.DESC_MIN_CHARS}）：")
    append("正 **$shortPos** 行 / 层① **$shortNeg1** 行")
    append("（判据＝纳入数 − 本表走 d 数；这两行的行数**进 d 的 DF 统计、推理侧却永不走 d**，")
    append("按裁定 A 保持现状，只要求可见）。\n")

    append("\n## 4. 留出集表现（模型没见过留出条目；留出条目按推理同一路由打分）\n\n")
    append("| 阈值 | 误杀留出正样本 | 拦下留出负样本 |\n|---|---|---|\n")
    Learner.curve(oosModel, holdPos, holdNeg, reachable).forEach { p ->
        append("| ").append(f2(p.threshold)).append(" | ")
        append("${p.killPos} | ${p.catchNeg}/${p.negTotal} |\n")
    }

    val topT = shipped.filter { it.fragment.startsWith(FilterFeatures.TITLE_PREFIX) }
    val topD = shipped.filter { it.fragment.startsWith(FilterFeatures.DESC_PREFIX) }
    append("\n## 5. 权重最高的片段（分通道各取前 10）\n\n")
    append("### 5.1 题名通道 `t:`\n\n| 片段 | 权重 | 负命中 | 正命中 |\n|---|---|---|---|\n")
    topT.take(10).forEach {
        append("| `${it.fragment}` | ${f4(it.weight)} | ${it.negHits} | ${it.posHits} |\n")
    }
    append("\n### 5.2 简介通道 `d:`\n\n| 片段 | 权重 | 负命中 | 正命中 |\n|---|---|---|---|\n")
    topD.take(10).forEach {
        append("| `${it.fragment}` | ${f4(it.weight)} | ${it.negHits} | ${it.posHits} |\n")
    }

    append("\n## 6. support 直方图（负命中数 → 片段个数，按通道分列）\n\n| 负命中 | 题名 t | 简介 d |\n|---|---|---|\n")
    val hT = topT.groupingBy { it.negHits.coerceAtMost(9) }.eachCount()
    val hD = topD.groupingBy { it.negHits.coerceAtMost(9) }.eachCount()
    (hT.keys + hD.keys).toSortedSet().forEach { k ->
        append("| ${if (k == 9) "9+" else k} | ${hT[k] ?: 0} | ${hD[k] ?: 0} |\n")
    }
    // 用户裁定 B（2026-10-28）：neg=0 桶加闸后恒为 0，但**被闸门丢弃的候选数本身也要可见**——
    // 否则「词表干净」和「闸门把一整族片段关在门外」这两件事在报告里长得一模一样。
    // 这两个数只从模型 meta 印（meta 由同一次 runTraining 的 DF 统计写出），报告侧不重算、不写死。
    append("\n- 被资格闸丢弃的 neg=0 候选片段：t **")
    append(shippedModel.meta.getValue("neg0_gated_out_t"))
    append("** 片 / d **")
    append(shippedModel.meta.getValue("neg0_gated_out_d"))
    append("** 片（资格闸 `negHits >= 1`，两通道同一条；权重仍为正，只是不进词表）\n")
    append("- 其中**没有这道闸就会占住出货名额**的那一段：t **")
    append(shippedModel.meta.getValue("neg0_would_enter_t"))
    append("** 片 / d **")
    append(shippedModel.meta.getValue("neg0_would_enter_d"))
    append("** 片（按同一排序取截断线以内的候选再数 neg=0；裁定 B 点名的题名指纹就是这个数，" +
        "它现在为 0 片进模型）\n")

    append("\n## 7. 模型文件\n\n")
    append("- 路径：`$PATH_MODEL`\n")
    append("- 体积：**$size B**（预算 131072 B）\n")
    append("- md5：**$digest**\n")
    append("- 特征数：${shipped.size}，出厂 `block_threshold=${FilterModel.DISABLED_THRESHOLD}`（不可达＝阶段二关闭）\n")
    append("- 特征：t 通道 **$tCount** 片 / d 通道 **$dCount** 片 / 合计 ${shipped.size} 片（`feature_domain=title_ngram+desc_ngram`）\n")
    append("- 预算：t `max_features=${shippedModel.meta.getValue("max_features")}` + d `d_max_features=$D_MAX_FEATURES` ≈ 上界 105 KiB，硬门 131072 B\n")
    append("- 写出后立刻用推理侧 `FilterModel.parse` 回读核对：阈值、`blockingEnabled`、")
    append("读回片数 == 写出片数（出货闸门 validateShipped），任一条不过就不会有这份文件\n")
    append(previousDiffSection(previous, shippedModel))

    // T1 遗留（deferred-to-T5）：字母表之外的字符究竟还有多少条真题名漏在那里
    val rows = corpus.positives + corpus.negatives
    val leaked = rows.map { Triple(it.title, it.normTitle, Learner.outsideFeatureAlphabet(it.title)) }
        .filter { it.third.isNotEmpty() }
    append("\n## 8. 放行线（**正文写在 `$PATH_RULINGS`，别写在这里**）\n\n")
    append("裁定 3：**误杀数必须为 0** 才能出包；上表任何一行「误杀」非 0，该阈值不可用。\n")
    append("阶段二真正打开前，必须先选定曲线里的哪一行、写明该行误杀数与拦下率，并把 `block_threshold`")
    append("从 1.01 改成那个值——**这些字落在 `$PATH_RULINGS` 里手维护**。本文件每次 `train` 整体重写，")
    append("把裁决写进本节等于让它活到下一次重训为止。\n")

    append("\n## 9. 特征字母表之外的残留（T1 遗留测量，`deferred-to-T5`）\n\n")
    append("尺子与 app 侧 `FilterFeaturesTest.isFeatureAlphabet` 同一把（两处各自硬编码一份）：")
    append("汉字 U+4E00–U+9FFF ∪ ASCII 数字 ∪ ASCII 字母。")
    append("**这把尺不是被强制的契约**——`FilterFeatures.of` 本身不做字母表过滤，特征域只由 `normTitle` ")
    append("的剥离表决定，所以这里数出来的就是真会进片段的东西。\n")
    append("口径：教材里每条题名**先过 `VideoNormalizer.normTitle`**，再看剩下的串里还有没有字母表之外的字符；")
    append("`normTitle` 自己剥掉的标点不计数（那是已经处理干净的部分）。\n\n")
    append("- 参与统计的题名：**${rows.size} 条**（正 ${corpus.positives.size} / 负 ${corpus.negatives.size}）\n")
    append("- 归一后仍有字母表之外字符的真题名：**${leaked.size} 条**")
    if (leaked.isEmpty()) {
        append("（零条：`normTitle` 的剥离表覆盖了教材里出现的全部标点，特征片段只可能是字母表内的字符）\n")
    } else {
        append("，占比 ${pct2(100.0 * leaked.size / rows.size)}\n")
        val distinct = leaked.flatMap { it.third }.distinct().sorted()
        append("- 泄漏到的字符种类（${distinct.size} 种）：")
        append(distinct.joinToString("、") { codepoint(it) }).append('\n')
        val shown = leaked.take(30)
        append("- 明细（共 ${leaked.size} 条，此处只列前 ${shown.size} 条，其余仅计入总数）：\n")
        shown.forEach { (title, norm, chars) ->
            append("  - 「$title」→ 归一后 `$norm` 残留 ")
            append(chars.joinToString("、") { codepoint(it) }).append('\n')
        }
        if (leaked.size > shown.size) {
            append("  - ……另有 ${leaked.size - shown.size} 条未列\n")
        }
    }

    // 9.1 简介通道（d）参与训练的条数与残留口径（R25 最小版：标题 + 条数 + 一句理由，不列字符种类）
    val posDn = corpus.positives.count { it.synopsis.isNotBlank() }
    val negDn = corpus.negatives.count { it.synopsis.isNotBlank() }
    append("\n### 9.1 简介通道（d）参与条数与残留口径\n\n")
    append("- 参与 d 通道训练的条数 = 正 $posDn + 负 $negDn = ${posDn + negDn}。\n")
    append("- 简介的切段规则本身就是字母表白名单（`FilterFeatures.synopsisFeatures` 第 8 步按 `isEffective` 切段），")
    append("字母表外的字符在切段那一步已被丢弃；逐字符残留要另立口径、留给下一轮，本节不重复列字符种类。\n")
    // R21-④：非空但有效字数为 0 的简介会静默产出空 d 特征集，核一次条数（纯函数，不吞）
    val zeroCharRows = rows.filter { it.synopsis.isNotBlank() }
        .count { FilterFeatures.synopsisFeatures(it.title, it.synopsis).effectiveChars == 0 }
    if (zeroCharRows == 0) {
        append("- 非空简介但**有效字数为 0**（切段后什么都不剩、静默产出空 d 特征集）的行：**0 条**。\n")
    } else {
        append("- 非空简介但**有效字数为 0** 的行：**$zeroCharRows 条**（这些条目走 d 通道时拿不到任何片段，须人工核对）。\n")
    }
}
