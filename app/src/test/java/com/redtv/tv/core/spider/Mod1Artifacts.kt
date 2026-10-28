package com.redtv.tv.core.spider

import java.io.File
import java.security.MessageDigest

/**
 * 出包门要读的三份件在 app 侧的读法：**教材派生表**（生成件）、**回测报告**（生成件）、
 * **裁决台账**（唯一的人手件）。
 *
 * 为什么收成一份：这三份东西在两个出包门测试类里各写一遍解析，改一处漏一处会让
 * 「跨件互校」悄悄失效——那正是这套门禁唯一的牙。
 *
 * 路径写法沿用仓里既有的双候选（app 模块跑测试时工作目录是 app/）：
 * `File(rel)` 命中不了就试 `File("../$rel")`。
 */
internal object Mod1Artifacts {

    /** 历史清退快照在裁决夹具里的段标记（与 `TrainingCorpus` 同一个） */
    private const val PURGE_MARKER = "#purges"

    const val CORPUS_REL = "app/src/test/resources/mod1_corpus.tsv"
    const val REPORT_REL = "docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md"
    const val LABELS_REL = "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
    const val RULING_REL = "app/src/test/resources/ruling_fixture.tsv"

    fun repoFile(rel: String): File =
        listOf(File(rel), File("../$rel")).firstOrNull { it.isFile } ?: error("找不到 $rel")

    /** 教材派生表的一行：明文 TSV `layer⇥norm_title⇥title⇥year⇥rows⇥sources` */
    data class CorpusRow(
        val layer: String,
        val normTitle: String,
        val title: String,
        val year: String,
        val rows: Int,
        val sources: String
    )

    /** 裁决台账的一行：`pool⇥id⇥title⇥year⇥synmatch⇥verdict⇥note⇥labeled_at`（verdict 在第 6 列） */
    data class LedgerRow(
        val pool: String,
        val id: String,
        val title: String,
        val year: String,
        val verdict: String
    )

    fun corpusText(): String = repoFile(CORPUS_REL).readText(Charsets.UTF_8)

    fun corpusRows(): List<CorpusRow> = corpusText().lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val c = line.split('\t')
            require(c.size >= 6) { "教材派生表行格式不对（要 6 列）：${line.take(80)}" }
            CorpusRow(c[0], c[1], c[2], c[3], c[4].toIntOrNull() ?: 0, c[5])
        }
        .toList()

    /** 派生表某一层的原始题名（title 列） */
    fun corpusTitles(layer: String): List<String> = corpusRows()
        .filter { it.layer == layer }
        .map { it.title }

    /** 派生表某一层折进来的原始裁决行数（rows 列求和） */
    fun corpusRawRows(layer: String): Int = corpusRows()
        .filter { it.layer == layer }
        .sumOf { it.rows }

    /** 派生表尾部记录的冲突剔除题名（正负两边都不进教材） */
    fun corpusConflicts(): List<String> = corpusText().lineSequence()
        .filter { it.startsWith("# 冲突剔除") }
        .flatMap { line ->
            line.substringAfter("：").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
        .toList()

    /** 裁决台账的数据行（注释/空行/表头不算） */
    fun ledgerRows(): List<LedgerRow> = repoFile(LABELS_REL).readLines().mapNotNull { raw ->
        val line = raw.trimEnd()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("pool")) return@mapNotNull null
        val c = line.split('\t')
        require(c.size >= 6) { "裁决台账行缺列（verdict 在第 6 列）：${c.joinToString("⇥")}" }
        LedgerRow(c[0], c[1], c[2], c[3], c[5])
    }

    /** 历史清退快照的一行：`id⇥title⇥year`（裁决夹具 `#purges` 段） */
    data class PurgeRow(val id: String, val title: String, val year: String)

    /**
     * 裁决夹具 `#purges` 段（历史清退快照）的数据行。
     *
     * 这份快照是**底账**：它一行都不许回写，撤销只发生在"台账判留"这一侧。
     * 读它是为了找出"哪些历史负裁决被撤销了"——也就是翻案那几条的案主。
     *
     * 解析口径与 `TrainingCorpus.purgeRulings` 一致（先整行 trim 再按制表符切，
     * 题名在第 2 列、年份在第 3 列且**原样**保留：`\N` 之类的怪值由 cleanYear 兜成空串）。
     */
    fun purgeSnapshot(): List<PurgeRow> {
        val text = repoFile(RULING_REL).readText(Charsets.UTF_8)
        val cut = text.indexOf(PURGE_MARKER)
        require(cut >= 0) { "裁决夹具缺少 $PURGE_MARKER 段" }
        return text.substring(cut + PURGE_MARKER.length).lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val c = line.split('\t')
                require(c.size >= 2) { "$PURGE_MARKER 段行格式不对：$line" }
                PurgeRow(c[0], c[1], c.getOrElse(2) { "" })
            }
            .toList()
    }

    fun reportText(): String = repoFile(REPORT_REL).readText(Charsets.UTF_8)

    /** 报告 §1 教材规模表的三行（折叠后条数）：正 / 负① / 负② */
    fun reportTextbook(): List<Int> {
        val out = ArrayList<Int>()
        reportText().lineSequence().forEach { raw ->
            val line = raw.trim()
            if (!line.startsWith("|")) return@forEach
            val cells = line.removeSurrounding("|").split("|").map { it.trim() }
            if (cells.size != 4) return@forEach
            val isTextbookRow = cells[0] == "正" ||
                (cells[0] == "负" && (cells[1].startsWith("①") || cells[1].startsWith("②")))
            if (!isTextbookRow) return@forEach
            cells[2].toIntOrNull()?.let { out += it }
        }
        check(out.size == 3) { "报告 §1 教材规模表读出 ${out.size} 行，应为 3 行" }
        return out
    }

    /** 报告 §2 阈值曲线：(阈值, 误杀正样本数)。只认纯数字的阈值行，出厂那一行（1.01）不算 */
    fun reportCurve(): List<Pair<Double, Int>> {
        val out = ArrayList<Pair<Double, Int>>()
        var inSection = false
        reportText().lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("## ")) {
                inSection = line.startsWith("## 2.")
                return@forEach
            }
            if (!inSection || !line.startsWith("|")) return@forEach
            val cells = line.removeSurrounding("|").split("|").map { it.trim() }
            if (cells.size != 4) return@forEach
            val th = cells[0].toDoubleOrNull() ?: return@forEach
            val kill = cells[1].toIntOrNull() ?: return@forEach
            out += th to kill
        }
        check(out.isNotEmpty()) { "报告 §2 阈值曲线读不出行" }
        return out
    }

    fun md5(file: File): String =
        MessageDigest.getInstance("MD5").digest(file.readBytes())
            .joinToString("") { String.format("%02x", it) }
}
