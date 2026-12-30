package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterModel
import java.io.File

/**
 * D12「生成件不许手改」的机器化（spec §12.1 末段）。
 *
 * 单看一份生成件分不清「手改」和「教材本来就该随裁决演进」。**抓得住的只有一种**：同一件事实
 * 被两处各记一次，而且两处由同一次运行写出。`train` 一次跑同时写模型、教材派生表、回测报告，
 * 三处都带 pos/neg1/neg2，报告和模型文件又各自记了模型的 md5、体积、特征数；派生表则和台账
 * 是同一份负裁决的两面。手改任一边，另一（两）边就对不上。
 *
 * 所以这里是**跨件互校**，不是「和上一次运行比差异」——后者天天报警。
 * 唯一的例外：`mod1_corpus.tsv` 与**当前**裁决源之间允许有时间差（裁决改完到下一次 `train` 之间
 * 必然落后）。那种不一致只报「过期」（fatal=false，提示该重训），也绝不报「手改」。
 * 这条区别就是 [Finding.fatal] 存在的唯一理由。
 *
 * 除 [scan] 之外不做 IO：六份文本由调用方读盘喂进来，判定才是可测的。
 */
internal object GeneratedHygiene {

    data class Finding(val file: String, val problem: String, val fatal: Boolean)

    const val LEDGER_HEADER = "pool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at"
    const val LEDGER_COLUMNS = 8

    data class Input(
        val modelText: String,
        val modelBytes: Int,
        val modelMd5: String,
        val corpusText: String,
        /** null = 现在重算不出来（asset 库读不到）；这种情况**不许**冒充成「过期」 */
        val corpusFresh: String?,
        val reportText: String,
        val ledgerText: String,
        val purgeDisk: String?,
        /** null = 台账读不出来，派生表没法互校（台账那条问题会另行点名） */
        val purgeDerived: String?,
        val history: String?
    )

    private val MD5_LINE = Regex("- md5：\\*\\*([0-9a-f]{32})\\*\\*")
    internal fun reportMd5(report: String): String? = MD5_LINE.find(report)?.groupValues?.get(1)
    private val SIZE_LINE = Regex("- 体积：\\*\\*(\\d+) B\\*\\*")
    private val FEATURES_LINE = Regex("- 特征数：(\\d+)，出厂 `block_threshold=([0-9.]+)`")

    /**
     * §3 路由表一行与模型 meta 的对应关系（裁定 A 的三格自洽只用这一个映射，两处不各写一份判据）。
     * [shortGroup] 指「纳入 d 训练但路由不达标」那行里本集合占第几个捕获组。
     */
    private data class RouteTarget(
        val name: String,
        val routeRe: Regex,
        val shortGroup: Int,
        val totalInMeta: String?,
        val dCountInMeta: String?
    )

    fun check(i: Input): List<Finding> {
        val out = ArrayList<Finding>()

        val model = runCatching { FilterModel.parse(i.modelText) }.getOrNull()
        if (model == null) {
            out.add(Finding(PATH_MODEL, "模型文件解析失败：不像 :tools:trainer:train 写出来的样子", true))
            // 后面每一条都要读它，先停——继续吐出来的只会是一串假问题
            return out
        }
        if (model.blockThreshold != FilterModel.DISABLED_THRESHOLD) {
            out.add(
                Finding(
                    PATH_MODEL,
                    "block_threshold=${model.blockThreshold}，出厂只能是 ${FilterModel.DISABLED_THRESHOLD}（spec §12.2：开关只能由用户另裁）",
                    true
                )
            )
        }

        // 1) 模型 meta 自己内部：feature_count vs 实际片数
        val declaredFeatures = model.meta["feature_count"]?.toIntOrNull()
        if (declaredFeatures == null) {
            out.add(Finding(PATH_MODEL, "模型 meta 里读不到 feature_count", true))
        } else if (declaredFeatures != model.weights.size) {
            out.add(Finding(PATH_MODEL, "meta 自报特征数 $declaredFeatures，实际片数 ${model.weights.size}", true))
        }

        // 1b) 双通道：前缀、t/d 分项、v2 meta 读数（判据全部从代码常量或模型自身派生，不钉写死计数）
        val stray = model.weights.keys.filterNot {
            it.startsWith(FilterFeatures.TITLE_PREFIX) || it.startsWith(FilterFeatures.DESC_PREFIX)
        }
        if (stray.isNotEmpty()) {
            out.add(Finding(PATH_MODEL, "权重键没有 t:/d: 前缀：${stray.take(10)}", true))
        }
        val tMeta = model.meta["t_feature_count"]?.toIntOrNull()
        val dMeta = model.meta["d_feature_count"]?.toIntOrNull()
        if (tMeta == null || dMeta == null) {
            out.add(Finding(PATH_MODEL, "模型 meta 缺 t_feature_count / d_feature_count", true))
        } else if (tMeta + dMeta != model.weights.size) {
            out.add(Finding(PATH_MODEL, "t($tMeta) + d($dMeta) ≠ 实际片数 ${model.weights.size}", true))
        } else if (tMeta != model.weights.keys.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }) {
            out.add(Finding(PATH_MODEL, "t_feature_count=$tMeta 与实际 t: 片数不符", true))
        } else if (dMeta != model.weights.keys.count { it.startsWith(FilterFeatures.DESC_PREFIX) }) {
            out.add(Finding(PATH_MODEL, "d_feature_count=$dMeta 与实际 d: 片数不符", true))
        }
        if (model.meta["neg2_count"] != "0") {
            out.add(Finding(PATH_MODEL, "neg2_count=${model.meta["neg2_count"]}，层② 不许进教材", true))
        }
        if (model.meta["feature_domain"] != "title_ngram+desc_ngram") {
            out.add(Finding(PATH_MODEL, "feature_domain=${model.meta["feature_domain"]}", true))
        }
        if (model.meta["model_version"] != "2") {
            out.add(Finding(PATH_MODEL, "model_version=${model.meta["model_version"]}，应为 2", true))
        }
        if (model.meta["desc_max_chars"] != FilterFeatures.DESC_MAX_CHARS.toString() ||
            model.meta["desc_min_chars"] != FilterFeatures.DESC_MIN_CHARS.toString()
        ) {
            out.add(Finding(PATH_MODEL, "desc_max_chars/desc_min_chars 与代码常量不一致", true))
        }
        if (model.meta["excluded_pos_count"] != TrainingCorpus.EXCLUDED_POSITIVES.size.toString()) {
            out.add(
                Finding(
                    PATH_MODEL,
                    "excluded_pos_count=${model.meta["excluded_pos_count"]}，应为 ${TrainingCorpus.EXCLUDED_POSITIVES.size}",
                    true
                )
            )
        }
        // d 覆盖：报告 §1 的两个数必须与 meta 的 d_pos_count/d_neg_count 同源
        val dCover = Regex("d 通道覆盖：正 \\*\\*(\\d+)\\*\\* / 负 \\*\\*(\\d+)\\*\\*").find(i.reportText)
        if (dCover == null) {
            out.add(Finding(PATH_REPORT, "报告 §1 读不出 d 通道覆盖两数", true))
        } else {
            if (dCover.groupValues[1] != model.meta["d_pos_count"]) {
                out.add(Finding(PATH_REPORT, "报告 §1 d 正覆盖 ${dCover.groupValues[1]} ≠ meta d_pos_count", true))
            }
            if (dCover.groupValues[2] != model.meta["d_neg_count"]) {
                out.add(Finding(PATH_REPORT, "报告 §1 d 负覆盖 ${dCover.groupValues[2]} ≠ meta d_neg_count", true))
            }
        }

        // 1c) 用户裁定 B（2026-10-28）的不变量：**权重区里一片 neg=0 都不许存在**。
        //     判据是语义的（「不许有」），不是「neg=0 必须等于某个数」那种写死计数钉（R23 同源）。
        //     从模型文件的注释列读，不在这里重算 DF——重算就等于给同一件事开第二个口径。
        val neg0Frags = weightLines(i.modelText).filter { it.contains("# neg=0 pos=") }.map { it.substringBefore('\t') }
        if (neg0Frags.isNotEmpty()) {
            out.add(
                Finding(
                    PATH_MODEL,
                    "权重区有 ${neg0Frags.size} 片 neg=0（用户裁定 B 的 `negHits >= 1` 资格闸失效，" +
                        "「只在红色片单出现」的题名指纹进了词表）：${neg0Frags.take(5).joinToString("、")}",
                    true
                )
            )
        }

        // 1d) 裁定 A（2026-10-28）的可见性：§3 的路由两行 + 「纳入 d 训练但路由不达标」那行必须与 meta 自洽。
        //     这三格都是「同一件事记两处」，手改任意一处当场对不上；判据全是算式，没有写死的行数。
        val shortLine = Regex(
            "纳入 d 训练但路由不达标（有效字数 < \\d+）：正 \\*\\*(\\d+)\\*\\* 行 / 层① \\*\\*(\\d+)\\*\\* 行"
        ).find(i.reportText)
        if (shortLine == null) {
            // 整行缺失只报一次（两个集合共用这一行，循环里各报会把一条真问题刷成两条）
            out.add(Finding(PATH_REPORT, "报告 §3 缺「纳入 d 训练但路由不达标」那一行（裁定 A 要求可见）", true))
        }
        for (target in listOf(
            RouteTarget(
                "教材正样本", Regex("\\| 教材正样本 \\| (\\d+) \\| (\\d+) \\|"), 1,
                model.meta["pos_count"], model.meta["d_pos_count"]
            ),
            RouteTarget(
                "教材层①", Regex("\\| 教材层① \\| (\\d+) \\| (\\d+) \\|"), 2,
                model.meta["neg1_count"], model.meta["d_neg_count"]
            )
        )) {
            val name = target.name
            val row = target.routeRe.find(i.reportText)
            if (row == null) {
                out.add(Finding(PATH_REPORT, "报告 §3 读不出「$name」那行路由计数", true))
                continue
            }
            val d = row.groupValues[1].toIntOrNull()
            val t = row.groupValues[2].toIntOrNull()
            val totalN = target.totalInMeta?.toIntOrNull()
            val dIn = target.dCountInMeta?.toIntOrNull()
            if (d == null || t == null || totalN == null || dIn == null) {
                out.add(
                    Finding(
                        PATH_REPORT,
                        "报告 §3「$name」或 meta 的数读不出（走 d=[${row.groupValues[1]}] 走 t=[${row.groupValues[2]}] " +
                            "meta 总数=[${target.totalInMeta}] meta 纳入 d=[${target.dCountInMeta}]）",
                        true
                    )
                )
                continue
            }
            if (d + t != totalN) {
                out.add(
                    Finding(
                        PATH_REPORT,
                        "报告 §3「$name」走 d $d + 走 t $t ≠ 该集合总数 $totalN（路由是二选一，两格必须加回总数）",
                        true
                    )
                )
            }
            if (shortLine == null) continue
            val shortN = shortLine.groupValues[target.shortGroup].toIntOrNull()
            if (shortN == null) {
                out.add(Finding(PATH_REPORT, "报告 §3「纳入 d 训练但路由不达标」第 ${target.shortGroup} 格读不出", true))
            } else if (d + shortN != dIn) {
                out.add(
                    Finding(
                        PATH_REPORT,
                        "报告 §3「纳入 d 训练但路由不达标」($name)：走 d $d + 不达标 $shortN ≠ " +
                            "meta 的 d 纳入数 $dIn（这一行必须是算出来的差额，不是手抄）",
                        true
                    )
                )
            }
        }

        // 1e) §6 被资格闸丢弃的 neg=0 候选数与模型 meta 同源（裁定 B 要求的可见性）
        val gatedTMeta = model.meta["neg0_gated_out_t"]
        val gatedDMeta = model.meta["neg0_gated_out_d"]
        val enterTMeta = model.meta["neg0_would_enter_t"]
        val enterDMeta = model.meta["neg0_would_enter_d"]
        when {
            gatedTMeta == null || gatedDMeta == null || enterTMeta == null || enterDMeta == null ->
                out.add(
                    Finding(
                        PATH_MODEL,
                        "模型 meta 缺 neg0_gated_out_t/d 或 neg0_would_enter_t/d（裁定 B 的可见性读数）",
                        true
                    )
                )
            else -> {
                val gated = Regex("被资格闸丢弃的 neg=0 候选片段：t \\*\\*(\\d+)\\*\\* 片 / d \\*\\*(\\d+)\\*\\* 片")
                    .find(i.reportText)
                if (gated == null) {
                    out.add(Finding(PATH_REPORT, "报告 §6 缺「被资格闸丢弃的 neg=0 候选片段」那一行（裁定 B 要求可见）", true))
                } else {
                    if (gated.groupValues[1] != gatedTMeta) {
                        out.add(Finding(PATH_REPORT, "报告 §6 被资格闸丢弃 t ${gated.groupValues[1]} ≠ meta neg0_gated_out_t=$gatedTMeta", true))
                    }
                    if (gated.groupValues[2] != gatedDMeta) {
                        out.add(Finding(PATH_REPORT, "报告 §6 被资格闸丢弃 d ${gated.groupValues[2]} ≠ meta neg0_gated_out_d=$gatedDMeta", true))
                    }
                }
                // 「不加闸就会出货」那一段：这才是裁定 B 点名的题名指纹量级，必须与 meta 同源
                val enter = Regex("没有这道闸就会占住出货名额\\*\\*的那一段：t \\*\\*(\\d+)\\*\\* 片 / d \\*\\*(\\d+)\\*\\* 片")
                    .find(i.reportText)
                if (enter == null) {
                    out.add(Finding(PATH_REPORT, "报告 §6 缺「没有这道闸就会占住出货名额」那一行（裁定 B 要求把量级报出来）", true))
                } else {
                    if (enter.groupValues[1] != enterTMeta) {
                        out.add(Finding(PATH_REPORT, "报告 §6 不加闸会占出货名额 t ${enter.groupValues[1]} ≠ meta neg0_would_enter_t=$enterTMeta", true))
                    }
                    if (enter.groupValues[2] != enterDMeta) {
                        out.add(Finding(PATH_REPORT, "报告 §6 不加闸会占出货名额 d ${enter.groupValues[2]} ≠ meta neg0_would_enter_d=$enterDMeta", true))
                    }
                }
            }
        }

        // 2) 模型 vs 报告 §7：md5、体积、特征数、阈值字面
        reportMd5(i.reportText).let {
            when {
                it == null -> out.add(Finding(PATH_REPORT, "报告 §7 读不出 md5 那行", true))
                it != i.modelMd5 -> out.add(Finding(PATH_REPORT, "报告写 md5=$it，盘上模型算出来是 ${i.modelMd5}", true))
                else -> {}
            }
        }
        SIZE_LINE.find(i.reportText)?.groupValues?.get(1)?.toIntOrNull().let {
            when {
                it == null -> out.add(Finding(PATH_REPORT, "报告 §7 读不出体积那行", true))
                it != i.modelBytes -> out.add(Finding(PATH_REPORT, "报告写体积 $it B，模型文件实测 ${i.modelBytes} B", true))
                else -> {}
            }
        }
        FEATURES_LINE.find(i.reportText)?.let { m ->
            val reported = m.groupValues[1].toIntOrNull()
            if (reported != model.weights.size) {
                out.add(Finding(PATH_REPORT, "报告写特征数 $reported，模型实测 ${model.weights.size}", true))
            }
        } ?: out.add(Finding(PATH_REPORT, "报告 §7 读不出「特征数 …出厂 block_threshold=…」那行", true))

        // 3) 报告 §1 vs 模型 meta vs 教材表——三个来源同一组数
        val tb = runCatching { Retrain.textbookCounts(i.reportText) }.getOrNull()
        if (tb == null) {
            out.add(Finding(PATH_REPORT, "报告 §1 三行读不出来，教材规模没法互校", true))
        } else {
            val metaPos = model.meta["pos_count"]?.toIntOrNull()
            val metaNeg1 = model.meta["neg1_count"]?.toIntOrNull()
            val metaNeg2 = model.meta["neg2_count"]?.toIntOrNull()
            if (metaPos == null || metaNeg1 == null || metaNeg2 == null) {
                out.add(Finding(PATH_MODEL, "模型 meta 缺 pos_count/neg1_count/neg2_count 之一", true))
            } else {
                val fromModel = Retrain.Textbook(metaPos, metaNeg1, metaNeg2)
                val fromCorpus = Retrain.Textbook(
                    layerRows(i.corpusText, "pos"), layerRows(i.corpusText, "neg1"), layerRows(i.corpusText, "neg2")
                )
                // 模型↔报告必须单独比一次：只比「模型↔教材」「教材↔报告」时，单改模型 meta
                // 只会撞出一条（模型 vs 教材），而三处冗余本该同时露头。
                if (fromModel != tb) {
                    out.add(Finding(PATH_REPORT, "报告 §1 ${tb.pos}/${tb.neg1}/${tb.neg2} 与模型 meta ${fromModel.pos}/${fromModel.neg1}/${fromModel.neg2} 不符", true))
                }
                if (fromModel != fromCorpus) {
                    out.add(Finding(TrainingCorpus.PATH_OUT, "教材表 ${fromCorpus.pos}/${fromCorpus.neg1}/${fromCorpus.neg2} 与模型 meta ${fromModel.pos}/${fromModel.neg1}/${fromModel.neg2} 不符", true))
                }
                if (fromCorpus != tb) {
                    out.add(Finding(PATH_REPORT, "报告 §1 ${tb.pos}/${tb.neg1}/${tb.neg2} 与教材表 ${fromCorpus.pos}/${fromCorpus.neg1}/${fromCorpus.neg2} 不符", true))
                }
            }
        }

        // 4) 台账：唯一允许手改的文件，所以只查手改有没有把格式改坏
        ledgerProblems(i.ledgerText).forEach {
            out.add(Finding(ReviewLedger.PATH, it, true))
        }

        // 5) 派生表 vs 台账投影：半截写与手改都在这条上露头，都是致命
        if (i.purgeDerived == null) {
            out.add(Finding(ReviewPurgeTable.PATH, "台账读不出来，派生表没法与它互校（先修台账）", false))
        } else {
            ReviewPurgeTable.drift(i.purgeDisk, i.purgeDerived)?.let {
                out.add(Finding(ReviewPurgeTable.PATH, "派生表与台账推出的表不一致：$it", true))
            }
        }

        // 6) 历史表：还没生成过不是问题；生成了就必须结构完整、末行 md5 等于盘上模型
        if (i.history != null) {
            val first = i.history.lineSequence().firstOrNull { it.isNotBlank() }
            if (first != Retrain.HEADER) {
                out.add(Finding(Retrain.PATH_HISTORY, "表头与 Retrain.COLUMNS 不一致（生成件被手改或版本混了）", true))
            } else {
                i.history.split("\n").filter { it.isNotBlank() }.drop(1).forEachIndexed { n, line ->
                    val cells = line.split('\t')
                    if (cells.size != Retrain.COLUMNS.size) {
                        out.add(Finding(Retrain.PATH_HISTORY, "第 ${n + 2} 行 ${cells.size} 列，应为 ${Retrain.COLUMNS.size} 列", true))
                    }
                }
                if (!Retrain.gateGreen(i.history, i.modelMd5)) {
                    out.add(
                        Finding(
                            Retrain.PATH_HISTORY,
                            "retrain_history.tsv 末行 md5 与盘上模型不符，或未吸收（第 9 格）不为 0：要么手改了模型或历史，要么最近一次重训没落地",
                            true
                        )
                    )
                }
            }
        }

        // 7) 教材表 vs 当前裁决源：这一条永远是「过期」，不是「手改」
        if (i.corpusFresh == null) {
            out.add(Finding(TrainingCorpus.PATH_OUT, "教材重算失败（asset 库读不到或裁决源坏了）：这条不判手改", false))
        } else if (i.corpusText != i.corpusFresh) {
            out.add(Finding(TrainingCorpus.PATH_OUT, "教材表与当前裁决源不一致：过期（改过裁决还没重训），下一次 train 会整体重写", false))
        }

        return out
    }

    /** 教材表里某一层的行数（表头/注释不算） */
    private fun layerRows(corpusText: String, layer: String): Int = corpusText.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .count { it.split('\t').firstOrNull() == layer }

    /**
     * 模型权重区的原始行（标记行之后、非空非注释，去掉行尾 `\r`）。
     * 只把行捞出来，不解析权重——解析口径以 `FilterModel.parse` 为准，这里再实现一遍就是第二个口径。
     */
    private fun weightLines(modelText: String): List<String> =
        modelText.substringAfter(FilterModel.WEIGHTS_MARKER, "").lineSequence()
            .map { it.removeSuffix("\r") }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .toList()

    /**
     * 台账是**唯一允许手改**的文件，所以这里不判内容对不对，只判手改有没有把格式改坏。
     * 一次报全（不抛第一个）：这种检查的价值在于让人一眼看到坏了几行。
     * `ReviewLedger.parse` 用 `>= 8` 是给读旧行留的宽松；这里反过来用 `!= 8`——
     * 多出来的列只能是有人在编辑器里敲了制表符，2026-10-26 实测盘上 223 行数据全是整 8 列。
     */
    fun ledgerProblems(text: String): List<String> {
        val bad = ArrayList<String>()
        for ((i, raw) in text.split("\n").withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#")) continue
            if (line == LEDGER_HEADER) continue
            val c = line.split('\t')
            if (c.size != LEDGER_COLUMNS) {
                bad.add("第 ${i + 1} 行 ${c.size} 列（台账一行 $LEDGER_COLUMNS 列）：[${line.take(60)}]")
            } else if (Verdict.values().none { it.wire == c[5] }) {
                bad.add("第 ${i + 1} 行 verdict=[${c[5]}] 不是 ${Verdict.values().joinToString("/") { v -> v.wire }} 之一")
            }
        }
        return bad
    }

    /**
     * 读盘版。依赖工作目录 = 仓库根（`train`/`review`/`test` 三个任务的 workingDir 都钉在 rootDir），
     * 因为 `TrainingCorpus.build()` 内部用的是相对路径。
     */
    fun scan(root: File): List<Finding> {
        fun read(rel: String): String = File(root, rel).readText(Charsets.UTF_8)
        fun exists(rel: String): Boolean = File(root, rel).isFile

        val modelBytes = File(root, PATH_MODEL).readBytes()
        val ledger = read(ReviewLedger.PATH)
        val negatives = runCatching { ReviewLedger.negativesOf(ReviewLedger.parse(ledger)) }.getOrNull()
        return check(
            Input(
                modelText = String(modelBytes, Charsets.UTF_8),
                modelBytes = modelBytes.size,
                modelMd5 = md5(modelBytes),
                corpusText = read(TrainingCorpus.PATH_OUT),
                corpusFresh = runCatching { TrainingCorpus.toTsv(TrainingCorpus.build()) }.getOrNull(),
                reportText = read(PATH_REPORT),
                ledgerText = ledger,
                purgeDisk = if (exists(ReviewPurgeTable.PATH)) read(ReviewPurgeTable.PATH) else null,
                purgeDerived = negatives?.let { runCatching { ReviewPurgeTable.derive(it) }.getOrNull() },
                history = if (exists(Retrain.PATH_HISTORY)) read(Retrain.PATH_HISTORY) else null
            )
        )
    }

    fun format(findings: List<Finding>): String {
        if (findings.isEmpty()) return "  生成件跨件互校：全绿"
        return findings.joinToString("\n") { "  ${if (it.fatal) "!" else "-"} ${it.file}：${it.problem}" }
    }
}
