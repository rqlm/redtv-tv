package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.VideoNormalizer
import java.io.File
import java.security.MessageDigest
import java.sql.DriverManager

/**
 * 出包门要读的三份件在 app 侧的读法：**教材派生表**（生成件）、**回测报告**（生成件）、
 * **裁决台账**（唯一的人手件），外加**预置片库**（简介的那一路证据）。
 *
 * 为什么收成一份：这几份东西在两个出包门测试类里各写一遍解析，改一处漏一处会让
 * 「跨件互校」悄悄失效——那正是这套门禁唯一的牙。
 *
 * 片库为什么也收进来：v2 模型**以简介为主**，出包门要按推理侧同一口径打分，简介只能从
 * `tb_video.description` 现取（教材派生表不带简介，那是它的形状）。两处各写一份取法，
 * 就会出现「一边按简介打分、一边按题名打分」的门禁自己不同源。
 *
 * 路径写法沿用仓里既有的双候选（app 模块跑测试时工作目录是 app/）：
 * `File(rel)` 命中不了就试 `File("../$rel")`。
 */
internal object Mod1Artifacts {

    /** 历史清退快照在裁决夹具里的段标记（与 `TrainingCorpus` 同一个） */
    private const val PURGE_MARKER = "#purges"

    // L4 阶段 D：夹具随测试搬到本模块的 test resources（仓库根相对路径）
    const val CORPUS_REL = "core/spider/src/test/resources/mod1_corpus.tsv"
    const val REPORT_REL = "docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md"
    const val LABELS_REL = "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
    const val RULING_REL = "app/src/test/resources/ruling_fixture.tsv"
    const val DB_REL = "app/src/main/assets/redtv.db"

    fun repoFile(rel: String): File =
        // L4 阶段 D：测试随采集器搬到 :core:spider（工作目录 core/spider），仓库根的相对层级比 app 多一层
        listOf(File(rel), File("../$rel"), File("../../$rel")).firstOrNull { it.isFile }
            ?: error("找不到 $rel")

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

    /**
     * 教材派生表的数据行。
     *
     * 注释行不是数据；**表头也不是**（`layer⇥norm_title⇥title⇥year⇥rows⇥sources` 第一格就叫 `layer`）。
     * 这条不是洁癖：表头混进来的话，它既不是 pos 也不是 neg1/neg2，任何「非正样本即负样本」的算法
     * 都会多出一条假负样本，而按层过滤的那几条门看不见它——两边读数差 1，却没人知道差在哪。
     */
    fun corpusRows(): List<CorpusRow> = corpusText().lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .filterNot { it.substringBefore('\t') == "layer" }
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

    // ===================== 预置片库（简介那一路的证据） =====================

    /**
     * 预置库的一行（**不筛 deleted/status**：活行与墓碑都要，负样本的简介要从墓碑那侧也能找到）。
     * 形状与训练侧的 `AssetRow` 逐字对应——两边各数一遍、各取各的简介，就必须同形状。
     */
    data class LibraryRow(val title: String, val year: String, val description: String, val live: Boolean)

    /**
     * 读预置库全表。
     *
     * **必须先复制到临时目录再开**：直接在 `assets` 里开库，sqlite 会长出 `redtv.db-wal` / `redtv.db-shm`，
     * Gradle 打 assets 时把它们一起塞进 APK（这坑踩过五次，`assets 目录不许有 sqlite 残留文件` 那条门就是它的墓碑）。
     *
     * `ORDER BY id` 不是美观：折叠时「简介同长取先出现的那行」= 取 id 最小的那行，靠的就是这个顺序，
     * 训练侧同一条 SQL 同一个排序，两边才会折出同一个简介。
     */
    private val libraryCache: List<LibraryRow> by lazy {
        val copy = File.createTempFile("redtv-mod1artifacts", ".db").apply { deleteOnExit() }
        repoFile(DB_REL).copyTo(copy, overwrite = true)
        val url = "jdbc:sqlite:" + copy.path.replace('\\', '/')
        val out = DriverManager.getConnection(url).use { c ->
            c.createStatement().use { st ->
                st.executeQuery(
                    "SELECT title, year, IFNULL(description, ''), " +
                        "CASE WHEN deleted = 0 AND status = 1 THEN 1 ELSE 0 END " +
                        "FROM tb_video ORDER BY id"
                ).let { rs ->
                    buildList {
                        // year 在库里可为 NULL，JDBC 取回 null；cleanYear 的入参是非空 String，统一兜成空串
                        while (rs.next()) {
                            add(LibraryRow(rs.getString(1) ?: "", rs.getString(2) ?: "", rs.getString(3) ?: "", rs.getInt(4) == 1))
                        }
                    }
                }
            }
        }
        copy.delete()
        out
    }

    fun libraryRows(): List<LibraryRow> = libraryCache

    /** 活条目（`deleted = 0 AND status = 1`），保持 id 升序 */
    fun liveRows(): List<LibraryRow> = libraryRows().filter { it.live }

    /** 归一年份：`cleanYear` 兜不成年份的一律当空年（与训练侧同一把尺） */
    fun normYear(year: String): String = VideoNormalizer.cleanYear(year) ?: ""

    /**
     * 撞年判据：年份相同**或任一侧空年**才算撞上（调用方已保证归一题名相同）。
     * 与 `TrainingCorpus.collides` 同一把尺——豁免的是「年异都非空的版本对」，一侧空年就没法证明不是同一部片。
     */
    fun yearCollides(a: String, b: String): Boolean = a == b || a.isBlank() || b.isBlank()

    /** 归一题名 → 库里的全部行（含墓碑）；负样本的简介要从这一份里找 */
    fun libraryIndex(): Map<String, List<LibraryRow>> =
        libraryRows().groupBy { VideoNormalizer.normTitle(it.title) }

    /** 「剔除正样本」的一对是否命中库里的某一行：同名 **且** 撞年（与 `TrainingCorpus.excludedHit` 同一把尺） */
    fun excludedHit(pair: Pair<String, String>, title: String, year: String): Boolean {
        if (VideoNormalizer.normTitle(pair.first) != VideoNormalizer.normTitle(title)) return false
        return yearCollides(year, normYear(pair.second))
    }

    /**
     * 派生表头部记录的「剔除正样本」清单（豆瓣已核实非红，不进教材也不进负样本），键 = (题名, 年份)。
     *
     * 键**必须带年份**：八对里《面具》剔的是 `2002`，而《面具》`2018` 仍在教材正样本里。
     * 只比题名的话，要么把还在教的那条也算成剔除（白名单过宽，门变钝），
     * 要么干脆对不上（门误红）。这份清单由训练器从 `EXCLUDED_POSITIVES` 现场写进表头，
     * 所以读它就是与那份名单同源——测试里一条都不许抄。
     */
    fun corpusExcludedPositives(): List<Pair<String, String>> = corpusText().lineSequence()
        .filter { it.startsWith("# 剔除正样本") }
        .flatMap { line ->
            line.substringAfter("：").split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { it.substringBefore('(').trim() to it.substringAfter('(', "").substringBefore(')').trim() }
        }
        .toList()

    /** 折叠后的一个正样本：一个归一题名一条，title/year 取首见行，简介取最长行（同长取 id 最小） */
    data class FoldedLive(val title: String, val year: String, val synopsis: String, val rows: Int)

    /**
     * 按推理/训练同一口径把活条目折成正样本：先按「剔除正样本」清单逐行剔掉，再按归一题名分组。
     *
     * 顺序很重要：**先剔后折**。《面具》`2002` 那条先落地、再折，就会把它的简介当成同名组里最长的那份，
     * 而教材用的其实是《面具》`2018` 的简介——简介一错，`d:` 片段就整组错位。
     */
    fun foldedPositives(excluded: List<Pair<String, String>>): Map<String, FoldedLive> {
        val kept = liveRows().filterNot { row -> excluded.any { excludedHit(it, row.title, row.year) } }
        val out = LinkedHashMap<String, FoldedLive>()
        for (r in kept) {
            val norm = VideoNormalizer.normTitle(r.title)
            val old = out[norm]
            out[norm] = if (old == null) {
                FoldedLive(r.title.trim(), normYear(r.year), r.description, 1)
            } else {
                old.copy(
                    rows = old.rows + 1,
                    synopsis = if (r.description.length > old.synopsis.length) r.description else old.synopsis
                )
            }
        }
        return out
    }

    /**
     * 负样本的简介：按「归一题名 + 撞年」从**全表**（含墓碑）取最长，同长取 id 最小，找不到就是空串。
     * 与 `TrainingCorpus.attachSynopsis` 同一把尺——教材的 `d:` 证据就是从这份简介长出来的。
     */
    fun synopsisFor(index: Map<String, List<LibraryRow>>, normTitle: String, year: String): String {
        var best = ""
        for (a in index[normTitle] ?: emptyList()) {
            if (a.description.isBlank()) continue
            if (!yearCollides(year, normYear(a.year))) continue
            if (a.description.length > best.length) best = a.description
        }
        return best
    }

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

    /**
     * 报告 §2 阈值曲线的一行：阈值、误杀正样本数、拦下负样本数与负样本总数。
     * `拦下负样本` 那一格在报告里是 `193/194` 这种写法，分子分母都取出来——分母是**报告自己声明的分母**，
     * 门拿它与教材现数的条数互校，分子才是与随包模型实测比的那个数。
     */
    data class CurveRow(val threshold: Double, val killPos: Int, val catchNeg: Int, val negTotal: Int)

    /**
     * 报告 §2 的整条阈值曲线。只认纯数字的阈值行——出厂那一行（`1.01（出厂＝关闭）`）不是可达档位，
     * 训练侧的 `curve` 对它按「全 0」处理，app 侧不必也不该重算它。
     */
    fun reportCurve(): List<CurveRow> {
        val out = ArrayList<CurveRow>()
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
            val caught = cells[2].split("/")
            require(caught.size == 2) { "报告 §2 的「拦下负样本」不是 分子/分母 的形状：${cells[2]}" }
            out += CurveRow(th, kill, caught[0].toInt(), caught[1].toInt())
        }
        check(out.isNotEmpty()) { "报告 §2 阈值曲线读不出行" }
        return out
    }

    /**
     * 报告 §3 通道路由表：首列标签 → (走简介通道, 走题名通道)。
     *
     * 这张表是**路由的读数**：app 侧接了简介以后，"哪些条目真的走简介"必须与训练侧同一把尺。
     * 标签原样留着（`活条目 872` 里那个总数是报告自己写的，由调用方拿去与现数的行数互校），
     * 这里不预先拆名，免得又变成第二份抄件。
     */
    fun reportRouting(): Map<String, Pair<Int, Int>> {
        val out = LinkedHashMap<String, Pair<Int, Int>>()
        var inSection = false
        reportText().lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("## ")) {
                inSection = line.startsWith("## 3.")
                return@forEach
            }
            if (!inSection || !line.startsWith("|")) return@forEach
            val cells = line.removeSurrounding("|").split("|").map { it.trim() }
            if (cells.size != 3) return@forEach
            val d = cells[1].toIntOrNull() ?: return@forEach
            val t = cells[2].toIntOrNull() ?: return@forEach
            out[cells[0]] = d to t
        }
        check(out.isNotEmpty()) { "报告 §3 通道路由表读不出行" }
        return out
    }

    /** 报告 §3 里「活条目」那一行（标签带着条数，由调用方与现数的条数互校） */
    fun reportRoutingLive(): Pair<String, Pair<Int, Int>> {
        val entry = reportRouting().entries.firstOrNull { it.key.startsWith("活条目") }
            ?: error("报告 §3 没有「活条目」那一行")
        return entry.key to entry.value
    }

    /**
     * 教材两层在 app 侧的**打分输入**：题名照派生表，简介按推理与训练同一把尺从预置库现取。
     *
     * 为什么收成一份而不是两个出包门类各写一遍：v2 模型以简介为主，而教材派生表**不带简介列**
     * （那是它的形状），所以 app 侧要按「和出货时一样的输入」打分，就只能把简介重新 join 出来。
     * join 的尺只有一把（`TrainingCorpus.foldLive` 与 `attachSynopsis`）：正样本「先按剔除清单剔行、
     * 再按归一题名折最长简介」，负样本「同名 + 撞年、含墓碑、取最长」。两处各写一份，
     * 就会出现一边按简介打分、一边按题名打分，而 join 错一部时 `d:` 片段整组错位——
     * 出处互校、阈值曲线、判别力三条门会红在彼此看不见的地方。
     */
    fun textbookInputs(): Pair<List<FilterInput>, List<FilterInput>> {
        val folded = foldedPositives(corpusExcludedPositives())
        val index = libraryIndex()
        val pos = corpusRows().filter { it.layer == "pos" }.map { row ->
            FilterInput(row.title, folded[row.normTitle]?.synopsis ?: error("教材正样本在片库折不出条目：${row.title}"))
        }
        val neg = corpusRows().filter { it.layer != "pos" }
            .map { FilterInput(it.title, synopsisFor(index, it.normTitle, it.year)) }
        return pos to neg
    }

    fun md5(file: File): String =
        MessageDigest.getInstance("MD5").digest(file.readBytes())
            .joinToString("") { String.format("%02x", it) }
}
