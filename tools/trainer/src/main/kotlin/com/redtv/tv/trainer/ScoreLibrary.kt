package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Mod1Text
import java.io.File
import java.util.Locale

/** 库里的一条待打分条目（只取打分要用的列：题名 + 简介，年份/来源分类只为人看表） */
data class LibraryTitle(
    val id: Long,
    val title: String,
    val year: String,
    val typeName: String,
    val description: String = ""
)

/** 打完分的一条：分数 = 符合度（越大越像红色题材）；`reason` 一律空串——模型通道不产片段证据，旧 n-gram 的片段不再进这张表，两套口径混排会读出一张假表 */
data class ScoredTitle(val row: LibraryTitle, val score: Double, val reason: String)

/**
 * 一次打分的完整输入。`control` 是**反向对照**：同一套码路径打到已清退的墓碑上，
 * 命中越多说明模型越认得自己该拦的东西——这是"模型成熟度"唯一不掺水的读数。
 */
data class ScoreReport(
    val libraryLabel: String,
    val modelLabel: String,
    val threshold: Double,
    val scored: List<ScoredTitle>,
    val control: List<ScoredTitle>,
    val thresholds: List<Double>
)

/**
 * Q6：把随包模型整库打一遍分，出「不保留」清单交人工复审。
 *
 * 打分口径全部走 app 侧同一份 [FilterRouter.judge]（经 [Mod1Scoring]，电脑侧装的是与盒子
 * 同一份 `model_int8.onnx`），这里不重算任何分数：手搓一遍就会得到一张和线上不一致的表，
 * 而这张表是要拿去做裁决的。题名与简介一起交过去，走哪一路由 `FilterRouter` 自己定；
 * 模型读不到时退回旧题名通道，退化路径与盒子逐位一样。
 */
object ScoreLibrary {

    /** 默认复审线＝不符合线（符合度 ≤0.25 判不保留）。放行线由用户在同一张档位表上改 --threshold 重跑，不在这儿拍板 */
    const val DEFAULT_THRESHOLD = FilterRouter.REJECT_LINE

    /** 档位表：符合度落在闭区间 [0.0, 1.0]，只列 0.5 以下的档更密（那是裁量区） */
    val BANDS = listOf(0.00, 0.10, 0.25, 0.50, 0.75, 0.85, 0.90)

    /** 符合度升序（越像红色越靠前）；同分时按 id 升序，保证两次跑出来的表逐行可比 */
    fun scoreAll(scoring: Mod1Scoring, titles: List<LibraryTitle>): List<ScoredTitle> =
        titles.map { ScoredTitle(it, scoring.score(it.title, it.description), "") }
            .sortedWith(compareBy<ScoredTitle> { it.score }.thenBy { it.row.id })

    /** 含边界：`score == threshold` 算不保留（符合度越低越该退） */
    fun dropped(scored: List<ScoredTitle>, threshold: Double): List<ScoredTitle> =
        scored.filter { it.score <= threshold }

    fun thresholdCounts(scored: List<ScoredTitle>, thresholds: List<Double>): List<Pair<Double, Int>> =
        thresholds.map { it to dropped(scored, it).size }

    /** 全量明细（保留的也在），供复核时换阈值不必重跑 */
    fun renderTsv(r: ScoreReport): String = buildString {
        append("id\ttitle\tyear\ttype_name\tscore\treason\tdropped\n")
        r.scored.forEach {
            append(it.row.id).append('\t').append(cell(it.row.title)).append('\t')
                .append(cell(it.row.year)).append('\t').append(cell(it.row.typeName)).append('\t')
                .append(f4(it.score)).append('\t').append(cell(it.reason)).append('\t')
                .append(if (it.score <= r.threshold) 1 else 0).append('\n')
        }
    }

    fun renderMarkdown(r: ScoreReport): String {
        val drop = dropped(r.scored, r.threshold)
        val controlDrop = dropped(r.control, r.threshold)
        return buildString {
            append("# Q6 全库模型打分表（交人工复审）\n\n")
            append("- 库：").append(r.libraryLabel).append('\n')
            append("- 模型：").append(r.modelLabel).append('\n')
            append("- 复审线 符合度 ≤ ").append(f4(r.threshold)).append("：不保留 **")
            .append(drop.size).append(" 部**（占活条目 ").append(pct(drop.size, r.scored.size)).append("）\n")
            append("- 口径：分数是**符合度**（越大越像红色题材），由随包 ONNX 模型对简介打；" +
                "简介有效字数不足 30 的那条退回旧 n-gram 题名通道，该通道不参与拦停\n\n")

            append("## 1. 档位计数（放行线在这张表上画）\n\n| 阈值 | 不保留部数 | 占活条目 |\n|---|---|---|\n")
            thresholdCounts(r.scored, r.thresholds).forEach { (th, n) ->
                append("| ").append(f4(th)).append(" | ").append(n).append(" | ")
                    .append(pct(n, r.scored.size)).append(" |\n")
            }

            append("\n## 2. 不保留明细（共 ").append(drop.size).append(" 部，符合度升序）\n\n")
            if (drop.isEmpty()) {
                append("本轮无条目。\n")
            } else {
                appendRowHeader()
                drop.forEachIndexed { i, s -> appendRow(i + 1, s) }
            }

            append("\n## 3. 反向对照：已清退墓碑侧（模型成熟度读数）\n\n")
            append("墓碑共 ").append(r.control.size).append(" 部，同一条码路径、同一复审线下命中 **")
            .append(controlDrop.size).append(" 部**（命中率 ")
            .append(pct(controlDrop.size, r.control.size)).append("）。\n")
            append("墓碑是逐条人工判死过的，模型认不出它们就等于认不出今天的非红片。\n\n")
            if (controlDrop.isNotEmpty()) {
                append("### 反向对照明细（前 ").append(minOf(50, controlDrop.size)).append(" 条）\n\n")
                appendRowHeader()
                controlDrop.take(50).forEachIndexed { i, s -> appendRow(i + 1, s) }
            }
        }
    }

    private fun StringBuilder.appendRowHeader() {
        append("| # | id | 题名 | 年份 | 来源分类 | 分数 | 命中片段 |\n|---|---|---|---|---|---|---|\n")
    }

    private fun StringBuilder.appendRow(no: Int, s: ScoredTitle) {
        append("| ").append(no).append(" | ").append(s.row.id).append(" | ")
            .append(cell(s.row.title)).append(" | ").append(cell(s.row.year)).append(" | ")
            .append(cell(s.row.typeName)).append(" | ").append(f4(s.score)).append(" | ")
            .append(if (s.reason.isEmpty()) "—" else "`" + s.reason + "`").append(" |\n")
    }

    /** TSV 里任何制表符/换行都会把列挤歪，Markdown 里的竖线会撑破表格，统一压成空格 */
    private fun cell(v: String): String = v.replace('\t', ' ').replace('\n', ' ').replace("|", " ").trim()

    private fun f4(v: Double): String = String.format(Locale.US, "%.4f", v)

    /** 空库时不除零：分母为 0 就印破折号，而不是把 NaN 写进给人看的表 */
    private fun pct(n: Int, total: Int): String =
        if (total <= 0) "—" else String.format(Locale.US, "%.1f%%", 100.0 * n / total)
}

/**
 * 显式动作：`bash ./gradlew --offline :tools:trainer:scoreLibrary -Pdb=<导出库> -Pout=<目录>`。
 * 只读库、只写清单，**一个字节都不改片库、不改阈值、不改模型**。
 */
fun main(args: Array<String>) {
    val dbPath = arg(args, "--db") ?: error("缺 --db <设备导出的 redtv-*.db>")
    val outDir = File(arg(args, "--out") ?: error("缺 --out <输出目录>")).apply { mkdirs() }
    val threshold = (arg(args, "--threshold") ?: ScoreLibrary.DEFAULT_THRESHOLD.toString())
        .toDoubleOrNull() ?: error("--threshold 不是数：${arg(args, "--threshold")}")
    require(threshold in 0.0..1.0) { "--threshold 必须落在符合度区间 [0.0, 1.0]，当前 $threshold" }

    val modelText = File(PATH_MODEL).readText(Charsets.UTF_8)
    val model = FilterModel.parse(modelText)
    require(model.weights.isNotEmpty()) {
        "$PATH_MODEL 读回 0 片权重 ⇒ 题名兜底通道只会回「未打分」（fit=${FilterModel.UNSCORED}），" +
            "在「符合度 ≤ 复审线」的判据下每条活条目都会被算成不保留，这张表没有意义"
    }
    val legacyLabel = "`$PATH_MODEL` md5 ${md5(modelText.toByteArray(Charsets.UTF_8))}，" +
        "${model.weights.size} 片，出厂 block_threshold=${model.blockThreshold}" +
        "（${if (model.blockingEnabled) "可达＝会拦停" else "不可达＝线上恒不拦停"}）"

    val db = File(dbPath)
    require(db.isFile) { "库文件不存在：$dbPath" }
    val scoring = Mod1Scoring.load(File("."))
    // 身份行按**实际在打分的对象**生成（B12-fix1 / I-1）：分数出自随包 ONNX 时，
    // 只印旧 n-gram 的 md5 就是让读表人把兜底通道的身份当成打分模型的身份——同份 md 的口径行会当场自相矛盾。
    val modelLabel = if (scoring.modelPresent) {
        "`${Mod1Scoring.PATH_ONNX}` md5 ${md5(File(Mod1Scoring.PATH_ONNX).readBytes())}" +
            " + `${Mod1Scoring.PATH_VOCAB}` md5 ${md5(File(Mod1Scoring.PATH_VOCAB).readBytes())}" +
            "，INT8 ELECTRA＝实际打分的是随包 ONNX（与盒子同一份，简介够长的那批由它出分）；" +
            "题名兜底通道：$legacyLabel"
    } else {
        "$legacyLabel；本轮模型未加载，分数全部来自题名兜底通道"
    }
    val live = readTitles(db, "deleted = 0 AND status = 1")
    val tomb = readTitles(db, "deleted = 1")
    val scored = ScoreLibrary.scoreAll(scoring, live)
    val control = ScoreLibrary.scoreAll(scoring, tomb)
    val report = ScoreReport(
        libraryLabel = "`${db.name}` 活条目 ${live.size} 部、墓碑 ${tomb.size} 部",
        modelLabel = modelLabel,
        threshold = threshold,
        scored = scored,
        control = control,
        thresholds = ScoreLibrary.BANDS
    )

    val md = File(outDir, "q6_review_table.md")
    val tsv = File(outDir, "q6_score_full.tsv")
    md.writeText(ScoreLibrary.renderMarkdown(report), Charsets.UTF_8)
    tsv.writeText(ScoreLibrary.renderTsv(report), Charsets.UTF_8)

    println("library=${db.name} live=${live.size} tomb=${tomb.size} threshold=${f4(threshold)}")
    println("dropped=${ScoreLibrary.dropped(scored, threshold).size} controlHit=${ScoreLibrary.dropped(control, threshold).size}")
    println("markdown=${md.path}")
    println("tsv=${tsv.path}")
}

private fun arg(args: Array<String>, name: String): String? =
    args.indexOfFirst { it == name }.takeIf { it >= 0 && it + 1 < args.size }?.let { args[it + 1] }

private fun f4(v: Double): String = String.format(Locale.US, "%.4f", v)

/**
 * 和 [TrainingCorpus.readLiveTitles] 同一个理由：**先复制到临时目录再开**。
 * 直接在备份文件旁边开库会长出 -wal/-shm，把归档目录弄脏，还会让 md5 核对失去意义。
 */
private fun readTitles(db: File, where: String): List<LibraryTitle> {
    val dir = java.nio.file.Files.createTempDirectory("redtv-score").toFile()
    val copy = File(dir, db.name)
    try {
        db.copyTo(copy, overwrite = true)
        return java.sql.DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
            c.createStatement().use { st ->
                st.executeQuery(
                    "SELECT id, title, year, type_name, IFNULL(SUBSTR(description, 1, ${Mod1Text.MAX_CHARS}), '') " +
                        "FROM tb_video WHERE $where ORDER BY id"
                ).let { rs ->
                    val out = ArrayList<LibraryTitle>()
                    while (rs.next()) {
                        out.add(
                            LibraryTitle(
                                id = rs.getLong(1),
                                title = rs.getString(2) ?: "",
                                year = rs.getString(3) ?: "",
                                typeName = rs.getString(4) ?: "",
                                // 截断宽度取 `Mod1Text.MAX_CHARS`，与盒子上的清洗同一档：
                                // 工具截得比盒子短，长简介那批打出来的分就不是同一个模型的同一个输入了
                                description = rs.getString(5) ?: ""
                            )
                        )
                    }
                    out
                }
            }
        }
    } finally {
        copy.delete()
        dir.delete()
    }
}
