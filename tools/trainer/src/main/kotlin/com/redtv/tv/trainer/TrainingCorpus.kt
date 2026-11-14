package com.redtv.tv.trainer

import com.redtv.tv.core.common.VideoNormalizer
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

/** 一行原始人工裁决（还没折叠） */
data class Ruling(val title: String, val year: String, val layer: String, val source: String)

/** 预置库的一行（不筛 deleted/status）：活行与墓碑都要，负样本的简介从全表取 */
data class AssetRow(val title: String, val year: String, val description: String, val live: Boolean)

/** 活条目的一行（折叠前的正样本输入） */
data class LiveRow(val title: String, val year: String, val description: String)

/** 教材里的一条：一个归一标题 + 层 + 它背后折进来的行数与出处 */
data class CorpusRow(
    val normTitle: String,
    val title: String,
    val year: String,
    val layer: String,
    val rows: Int,
    val sources: String,
    val synopsis: String = ""
)

data class Corpus(
    val positives: List<CorpusRow>,
    val negatives: List<CorpusRow>,
    val conflicts: List<String>,
    /**
     * 预置库活条目数（**冲突剔除前**）：教材正样本的口径锚。
     *
     * 之前派生表头部把这个数写死成 `正样本=预置库活条目(879)`，改一次片库它就过期一次——
     * 而片库本来就该被人工裁决改动，那行字等于把「裁决 → 重训」这条闭环锁死。
     * 现在它从 [TrainingCorpus.build] 现场数出来落盘，谁也不再手抄第二份。
     * 默认值取折叠后的原始行数（无冲突时两者相等），让手搓 [Corpus] 的测试不必多写一个字段。
     */
    val liveTitles: Int = positives.sumOf { it.rows },
    val excludedPos: Int = 0,
    val excludedNeg2: Int = 0,
    val liveRows: List<LiveRow> = emptyList()
)

/**
 * 冲突对的内部明细：真正撞上的那一"对"正负行。
 * 只在校验内部使用——`Corpus.conflicts` 的公开形状是测试契约（去重排序的归一题名），不动。
 */
private data class ConflictPair(val positive: CorpusRow, val negative: CorpusRow)

/**
 * MOD-1 教材装配。负样本只有两份来源，都是逐条人工裁决，一个片名都不手抄：
 * `ruling_fixture.tsv` 的 `#purges`（历史清退批次）与 `labels.tsv`（对答标注轮 + 10-21 截图批次）。
 *
 * 后来的翻案只改 `labels.tsv`：`keep` 不进教材，但会在装配时否决 `#purges` 里同名**且同年**的那行
 * （见 [applyKeepVeto]）。快照本身一条不许回写——它是 2026-10-12 那批 258 条与
 * `RedLinePurgeMigration.PURGES` 对账的底账，而且内容侧的清退照旧有效（片库那条还是墓碑）。
 *
 * 路径全部相对仓库根（`train` 与 `test` 两个任务都把 workingDir 钉在 rootDir）。
 */
object TrainingCorpus {

    const val PATH_RULING = "app/src/test/resources/ruling_fixture.tsv"
    const val PATH_LABELS = "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
    const val PATH_DB = "app/src/main/assets/redtv.db"
    // L4 拆分后教材派生表随采集器测试落到 core:spider，spider 侧 Mod1Artifacts.CORPUS_REL 是同一路径：
    // 两边必须一致，否则 train 写回旧位置、spider 读新位置（或反之），门禁只会在真跑时红。
    const val PATH_OUT = "core/spider/src/test/resources/mod1_corpus.tsv"

    const val LAYER_POS = "pos"
    const val LAYER_1 = "neg1"
    const val LAYER_2 = "neg2"

    private const val PURGE_MARKER = "#purges"
    private const val V_NOTRED = "notred"
    private const val V_RED_REJECT = "red-reject"
    private const val V_KEEP = "keep"

    /** 出处的两种前缀：`purge#` = 历史快照，`label#` = 现行裁决源——否决只跨前者生效 */
    private const val SOURCE_PURGE = "purge#"
    private const val SOURCE_LABEL = "label#"

    // 用户 2026-10-28 批准：豆瓣已核实为非红，从正样本剔除，**不进负样本**（改「无标签」）。
    // 作用域 = 归一题名 + 年份（相同，或任一侧空年）；《面具》2018 仍在库、仍进正样本。
    internal val EXCLUDED_POSITIVES = listOf(
        "上海风云" to "2004",
        "奠基者" to "2010",
        "新猛龙过江" to "2015",
        "新霍元甲" to "2001",
        "暗战风云" to "2017",
        "最后一张签证" to "2017",
        "跤王" to "2007",
        "面具" to "2002",
    )

    /** 层② 判据：只匹"军旅/年代"两张词表，其余一律算内容非红（层①） */
    fun layerOf(normTitle: String): String {
        val military = VideoNormalizer.CATEGORY_PATTERNS.getValue("军旅")
        val period = VideoNormalizer.CATEGORY_PATTERNS.getValue("年代")
        return if (military.containsMatchIn(normTitle) || period.containsMatchIn(normTitle)) LAYER_2 else LAYER_1
    }

    /** `#purges` 之后每行 `id⇥title⇥year`；标记之前的是判重语料，与教材无关 */
    fun purgeRulings(text: String): List<Ruling> {
        val cut = text.indexOf(PURGE_MARKER)
        require(cut >= 0) { "裁决夹具缺少 $PURGE_MARKER 段" }
        return text.substring(cut + PURGE_MARKER.length).lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val cols = line.split('\t')
                require(cols.size >= 2) { "$PURGE_MARKER 段行格式不对：$line" }
                Ruling(cols[1], cols.getOrElse(2) { "" }, layerOf(VideoNormalizer.normTitle(cols[1])), "$SOURCE_PURGE${cols[0]}")
            }
            .toList()
    }

    /** 标注表的一条数据行（还没分层、没筛裁决） */
    private data class LabelRow(val id: String, val title: String, val year: String, val verdict: String)

    /**
     * 标注表 `pool⇥id⇥title⇥year⇥synmatch⇥verdict⇥note⇥labeled_at` 的数据行，逐行校验后原样交出去。
     *
     * 注释行、空行、表头不是数据行，照旧跳过；**数据行**一旦残缺就当场报错（带文件与 1 基行号），
     * 不再 `.filter { it.size >= 6 }` 静默丢样本：裁决源是人工手改的文件，少一列的行必须被指到是哪一行，
     * 而不是表现成"教材数字对不上"。
     *
     * 题名归一为空同样是坏行——而且对 keep 也成立：空题名会塌成一个只靠年份的否决键，
     * 拿去撤清退表里的行等于凭空改名，所以这里不吃"keep 不进教材所以不用管"那条捷径。
     */
    private fun labelRows(text: String, sourcePath: String): List<LabelRow> {
        val out = ArrayList<LabelRow>()
        var lineNo = 0
        for (raw in text.lineSequence()) {
            lineNo++
            val line = raw.trimEnd()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("pool")) continue
            val c = line.split('\t')
            require(c.size >= 6) {
                "$sourcePath 第 $lineNo 行缺列（verdict 在第 6 列，实测只有 ${c.size} 列），" +
                    "不能当教材数据行：${c.joinToString("⇥")}"
            }
            require(VideoNormalizer.normTitle(c[2]).isNotEmpty()) {
                "$sourcePath 第 $lineNo 行题名归一后为空（verdict=${c[5]}），" +
                    "这样的裁决既进不了教材、也否决不了别的裁决：[${c[2]}]"
            }
            out.add(LabelRow(c[1], c[2], c[3], c[5]))
        }
        return out
    }

    /** 标注表里进负样本的两种裁决；keep / wrong-work / form-reject 是合法裁决，只是不进教材 */
    fun labelRulings(text: String, sourcePath: String = PATH_LABELS): List<Ruling> =
        labelRows(text, sourcePath).mapNotNull { row ->
            val layer = when (row.verdict) {
                V_NOTRED -> LAYER_1
                V_RED_REJECT -> LAYER_2
                else -> null
            } ?: return@mapNotNull null
            Ruling(row.title, row.year, layer, "$SOURCE_LABEL${row.id}:${row.verdict}")
        }

    /** 标注表里的「留」：不进教材，只作为 [applyKeepVeto] 的否决键；层留空，它不参与折叠 */
    fun keepRulings(text: String, sourcePath: String = PATH_LABELS): List<Ruling> =
        labelRows(text, sourcePath).filter { it.verdict == V_KEEP }
            .map { Ruling(it.title, it.year, "", "$SOURCE_LABEL${it.id}:$V_KEEP") }

    /** 否决键 = 归一题名 + `cleanYear` 年份（空年即空串）：只有完全同名同年才算撤销同一条裁决 */
    private fun vetoKey(title: String, year: String): String =
        VideoNormalizer.normTitle(title) + "|" + (VideoNormalizer.cleanYear(year) ?: "")

    /**
     * 用现行裁决源的 keep 撤销历史快照（`purge#` 出处）里的负样本，**精确到同名且同年那一行**。
     *
     * 为什么不直接删快照里的行：`ruling_fixture.tsv` 是 2026-10-12 那批 258 条的对账夹具，
     * `RulingTablesFixtureTest` 钉它的行数与 `RedLinePurgeMigration.PURGES` 一一对应；
     * 删一行就是篡改历史，而内容侧的清退依然有效（片库那条还是墓碑，恢复是另一码事、由用户裁）。
     *
     * keep 不去撤 `label#` 源的负样本：那是同一份文件里的改判，改的就是那一行本身。
     * 但同一份文件里同名同年既判不留又判留 = 裁决源自相矛盾，当场报错点名两处出处，
     * 让 build 静默选一边等于替用户改裁决。
     */
    fun applyKeepVeto(negatives: List<Ruling>, keeps: List<Ruling>): List<Ruling> {
        if (keeps.isEmpty()) return negatives
        val keys = keeps.mapTo(HashSet()) { vetoKey(it.title, it.year) }
        for (n in negatives) {
            val key = vetoKey(n.title, n.year)
            require(!(n.source.startsWith(SOURCE_LABEL) && key in keys)) {
                "裁决源自相矛盾：${n.source} 判「${n.title}」不留，" +
                    keeps.first { vetoKey(it.title, it.year) == key }.source + " 又判它留"
            }
        }
        return negatives.filterNot { it.source.startsWith(SOURCE_PURGE) && vetoKey(it.title, it.year) in keys }
    }

    /**
     * 取证口：数一遍每条 keep 否决到底命中了几行 `#purges` 快照。
     *
     * [applyKeepVeto] 本身只过滤，一条 keep 若因题名/年份打错而谁都没命中，结果与"没这条裁决"完全一样——
     * 静默无效。所以重训时把命中数打出来，让"这次到底撤掉了哪几行"有命令行痕迹。
     *
     * 不能对"每条 keep 至少命中 1 行"下断言：keep 同时是 [FilterModelRulingBatchTest] 的回测断言集，
     * 今日 47 条里 46 条在快照里根本没有同名同年行（2026-10-22 实测只有《海棠依旧》2004 命中），
     * 那样的 0 命中是设计使然，不是空转。真正的逐条空转由模型侧钉住：撤掉《海棠依旧》那条负样本后
     * 它的分数必须落回 0.5（`FilterModelRulingBatchTest`），keep 写错年份那条门当场变红。
     * 本函数只做 stdout 留痕，不改过滤结果：正样本/负样本的字节都不因这句话而变。
     */
    fun keepVetoHitReport(): List<Pair<Ruling, Int>> {
        val labelText = File(PATH_LABELS).readText()
        val purges = purgeRulings(File(PATH_RULING).readText())
        return keepRulings(labelText).map { k ->
            k to purges.count { vetoKey(it.title, it.year) == vetoKey(k.title, k.year) }
        }
    }

    /** 折叠键 = 归一标题 + 层：只合"同一个名字的重复裁决"，不同年份的不同作品不并成一条 */
    fun fold(rulings: List<Ruling>): List<CorpusRow> {
        val out = LinkedHashMap<String, CorpusRow>()
        for (r in rulings) {
            val norm = VideoNormalizer.normTitle(r.title)
            // 不再 `if (norm.isEmpty()) continue`：题名归一为空的裁决行是坏数据，静默丢等于偷偷改教材。
            // 到这一步手上只有 Ruling，所以报出处（purge#id / label#id:verdict / asset:live:年份）；
            // 两份裁决源里更精确的文件+行号已在各自读取函数报过，这里兜住手搓 Ruling 的调用方。
            require(norm.isNotEmpty()) { "裁决行题名归一后为空，不能进教材：出处 ${r.source} 题名 [${r.title}]" }
            // 折叠键必须写成 ${r.layer}：`"$norm|$r.layer"` 实测编译成 norm + "|" + r.toString() + ".layer"，
            // 年份与出处都被卷进键里，同名重复裁决一条都合不上（106/90 两个锚点直接变 111/95）。
            val key = "$norm|${r.layer}"
            val old = out[key]
            out[key] = if (old == null) {
                CorpusRow(norm, r.title.trim(), VideoNormalizer.cleanYear(r.year) ?: "", r.layer, 1, r.source)
            } else {
                old.copy(rows = old.rows + 1, sources = "${old.sources}+${r.source}")
            }
        }
        return out.values.toMutableList().apply { sortBy { it.normTitle } }
    }

    private fun excludedHit(exTitle: String, exYear: String, title: String, year: String): Boolean {
        val norm = VideoNormalizer.normTitle(title)
        if (VideoNormalizer.normTitle(exTitle) != norm) return false
        return collides(VideoNormalizer.cleanYear(year) ?: "", exYear)
    }

    /**
     * 读预置库**全表**（不筛 deleted/status）：正样本只取活行，负样本的简介则要从墓碑那侧也能找到。
     * **必须先复制到临时目录再开**：直接在 `assets` 里开库，sqlite 会长出 `redtv.db-wal` / `redtv.db-shm`，
     * Gradle 打 assets 时把它们一起塞进 APK（这坑踩过五次）。
     */
    fun readAssetRows(assetDbPath: String = PATH_DB): List<AssetRow> {
        val dir = Files.createTempDirectory("redtv-corpus").toFile()
        val copy = File(dir, "redtv.db")
        try {
            File(assetDbPath).copyTo(copy, overwrite = true)
            return DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
                c.createStatement().use { st ->
                    st.executeQuery(
                        "SELECT title, year, IFNULL(description, ''), " +
                            "CASE WHEN deleted = 0 AND status = 1 THEN 1 ELSE 0 END " +
                            "FROM tb_video ORDER BY id"
                    ).let { rs ->
                        val out = ArrayList<AssetRow>()
                        // year 列在库里可为 NULL，JDBC 取回的是 null 而不是空串，而 [VideoNormalizer.cleanYear]
                        // 的入参是非空 String（实测 NPE：Parameter specified as non-null is null），统一兜成空串。
                        while (rs.next()) {
                            out.add(
                                AssetRow(
                                    title = rs.getString(1) ?: "",
                                    year = rs.getString(2) ?: "",
                                    description = rs.getString(3) ?: "",
                                    live = rs.getInt(4) == 1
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

    /** 活条目（ORDER BY id 保持稳定：折叠时「同长取最小 id」靠这个顺序） */
    fun readLiveTitles(assetDbPath: String = PATH_DB): List<LiveRow> =
        readAssetRows(assetDbPath).filter { it.live }
            .map { LiveRow(it.title, it.year, it.description) }

    /** 正样本折叠：同组取**最长简介**；长度相同保留先出现的那行（SQL 已按 id 升序） */
    fun foldLive(rows: List<LiveRow>): List<CorpusRow> {
        val out = LinkedHashMap<String, CorpusRow>()
        for (r in rows) {
            val norm = VideoNormalizer.normTitle(r.title)
            require(norm.isNotEmpty()) { "预置库活条目题名归一后为空：[$r]" }
            val year = VideoNormalizer.cleanYear(r.year) ?: ""
            val key = "$norm|$LAYER_POS"
            val old = out[key]
            out[key] = if (old == null) {
                CorpusRow(norm, r.title.trim(), year, LAYER_POS, 1, "asset:live:${year.ifEmpty { "无年" }}", r.description)
            } else {
                old.copy(
                    rows = old.rows + 1,
                    sources = "${old.sources}+asset:live:${year.ifEmpty { "无年" }}",
                    synopsis = if (r.description.length > old.synopsis.length) r.description else old.synopsis
                )
            }
        }
        return out.values.toMutableList().apply { sortBy { it.normTitle } }
    }

    /** 负样本按「归一题名 + 撞年」从 asset 全表取最长简介；同长取先出现（id 最小），找不到就是空串 */
    fun attachSynopsis(rows: List<CorpusRow>, index: Map<String, List<AssetRow>>): List<CorpusRow> = rows.map { r ->
        var best: String? = null
        for (a in index[r.normTitle] ?: emptyList()) {
            if (a.description.isBlank()) continue
            if (!collides(r.year, VideoNormalizer.cleanYear(a.year) ?: "")) continue
            if (best == null || a.description.length > best.length) best = a.description
        }
        if (best == null) r else r.copy(synopsis = best)
    }

    /**
     * 撞名判据：年份相同**或任一侧空年**才算撞上（调用方已保证归一题名相同）。
     * 既有裁定豁免的是"年异**都非空**的版本对"，一侧空年就没法证明不是同一部片，
     * 按红线（宁可少一条证据，也不给模型留下自相矛盾的教材）算冲突。
     */
    private fun collides(posYear: String, negYear: String): Boolean =
        posYear == negYear || posYear.isBlank() || negYear.isBlank()

    /** 正×负逐对判定撞名，产出真正撞上的一对对；题名不同组的一律不进这里 */
    private fun conflictPairs(positives: List<CorpusRow>, negatives: List<CorpusRow>): List<ConflictPair> {
        val negByTitle = negatives.groupBy { it.normTitle }
        return positives.flatMap { p ->
            (negByTitle[p.normTitle] ?: emptyList())
                .filter { collides(p.year, it.year) }
                .map { ConflictPair(p, it) }
        }
    }

    /**
     * `overridePositives` / `overrideNegatives` 只给测试用：真冲突今天不存在，但护栏必须能被踩到；
     * 负样本侧也要能喂合成行，才能验证"只剔撞上的那一对、同名未撞年的行存活"。
     */
    fun build(
        overridePositives: List<Pair<String, String>>? = null,
        overrideNegatives: List<Ruling>? = null
    ): Corpus {
        val index: Map<String, List<AssetRow>>
        val positiveRows: List<LiveRow>
        val liveCount: Int
        val excludedPos: Int
        val allLive: List<LiveRow>

        if (overridePositives != null) {
            index = emptyMap()
            excludedPos = 0
            positiveRows = overridePositives.map { LiveRow(it.first, it.second, "") }
            allLive = positiveRows
            liveCount = positiveRows.size
        } else {
            val all = readAssetRows()
            index = all.groupBy { VideoNormalizer.normTitle(it.title) }
            val rawLive = all.filter { it.live }
            val kept = rawLive.filterNot { row ->
                EXCLUDED_POSITIVES.any { (t, y) -> excludedHit(t, y, row.title, row.year) }
            }
            excludedPos = rawLive.size - kept.size
            val missed = EXCLUDED_POSITIVES.filter { (t, y) ->
                rawLive.none { excludedHit(t, y, it.title, it.year) }
            }
            require(excludedPos == EXCLUDED_POSITIVES.size && missed.isEmpty()) {
                "8 部剔除只命中 $excludedPos 行（应为 ${EXCLUDED_POSITIVES.size}），没找到：$missed" +
                    "（片库换代了？改这份清单要重新取证，不许静默失效）"
            }
            positiveRows = kept.map { LiveRow(it.title, it.year, it.description) }
            allLive = rawLive.map { LiveRow(it.title, it.year, it.description) }
            liveCount = kept.size
        }

        val positives = foldLive(positiveRows)

        val ruledNegatives = overrideNegatives ?: run {
            // labels.tsv 只读一遍：notred/red-reject 进负样本，keep 负责否决历史快照里同名那行
            val labelText = File(PATH_LABELS).readText()
            applyKeepVeto(
                purgeRulings(File(PATH_RULING).readText()) + labelRulings(labelText),
                keepRulings(labelText)
            )
        }
        // 层②（红而用户不收）不进教材：必须在 applyKeepVeto 之后丢（自相矛盾检查要照跑）。
        // 计数口径与教材一致：折成教材行之后的条数（原始裁决行里有同名重复，23+26 折成 21+26=47）。
        val excludedNeg2 = fold(ruledNegatives.filter { it.layer == LAYER_2 }).size
        val negatives = attachSynopsis(fold(ruledNegatives.filter { it.layer != LAYER_2 }), index)

        // 撞名口径 = 归一标题 + 年份（相同，或任一侧空年。brief 正文只比题名，与它自己的锚点数字冲突，实测取与此一致的那条）：
        // 2026-10-13 的今天，196 条负样本与 871 个活条目题名按"只比题名"相撞 26 组，逐组核对**两侧年份都非空且互不相同**
        // （悬崖 判非红 2021 / 库内 2012；一触即发、秋蝉、太行山上、子夜、理发师……），全是"同名不同年的不同作品"，
        // 按项目既有裁定「年异都非空的版本对不连坐」它们不是同一部片，护栏不该动它们。
        // 若按只比题名执行，今天就会连带剔掉 26 条正样本 + 26 条负样本（含 3 条 red-reject 里的 2 条），
        // 锚点 871/196/172/24 全变 845/170/148/22 —— 教材数字是契约，所以改的是这一行判据，不是数字。
        // 空年一侧不豁免：判据精确到"年份相同或任一侧空年"，见 [collides]。
        val pairs = conflictPairs(positives, negatives)
        if (pairs.isEmpty()) {
            return Corpus(
                positives, negatives, emptyList(),
                liveTitles = liveCount, excludedPos = excludedPos,
                excludedNeg2 = excludedNeg2, liveRows = allLive
            )
        }
        // 检出是成对的，剔除也必须是成对的：只剔真正参与撞对的行，同名但年份没撞上的行留在自己那侧，
        // 否则一条冲突会顺手删掉别个年份版本的合法正样本——正是项目否掉的连坐，而正样本变少会削弱下游零误放。
        // CorpusRow 是数据类，同一侧不会有六字段全等的两行（折叠键不同→sources 必不同），按等值剔除即按行剔除。
        val dropPos = pairs.mapTo(HashSet()) { it.positive }
        val dropNeg = pairs.mapTo(HashSet()) { it.negative }
        return Corpus(
            positives = positives.filterNot { it in dropPos },
            negatives = negatives.filterNot { it in dropNeg },
            // 公开契约不变：去重排序的归一题名清单（成对明细只在上面两个集合里）
            conflicts = pairs.map { it.negative.normTitle }.distinct().sorted(),
            liveTitles = liveCount,
            excludedPos = excludedPos,
            excludedNeg2 = excludedNeg2,
            liveRows = allLive
        )
    }

    /** 派生表：训练用的实际输入，明文可 diff。**改教材 = 改裁决源再重跑，不手改这张表** */
    fun toTsv(corpus: Corpus): String = buildString {
        append("# MOD-1 教材派生表：由 :tools:trainer:train 从两份人工裁决源派生，勿手改\n")
        // 活条目数是**现场数出来的**（TrainingCorpus.build 里数的那一次），不是抄来的常量。
        // 抄过一次（写死 879），代价是每裁一次片库这行字就过期一次，而人工裁决本来就要改片库。
        append("# 正样本=预置库活条目(${corpus.liveTitles}) 层neg1=内容非红 层neg2=不进教材 行rows=折叠进来的裁决行数\n")
        append("# 剔除正样本（豆瓣已核实非红，不进教材也不进负样本，共 ${corpus.excludedPos} 行）：")
        append(EXCLUDED_POSITIVES.joinToString(",") { "${it.first}(${it.second})" }).append('\n')
        append("# 层② 退出教材：${corpus.excludedNeg2} 条（红而用户不收，模型可学桶之外）\n")
        append("layer\tnorm_title\ttitle\tyear\trows\tsources\n")
        (corpus.positives + corpus.negatives).forEach { r ->
            append(r.layer).append('\t').append(r.normTitle).append('\t').append(r.title).append('\t')
                .append(r.year).append('\t').append(r.rows).append('\t').append(r.sources).append('\n')
        }
        if (corpus.conflicts.isNotEmpty()) {
            append("# 冲突剔除（正负两边都不进）：").append(corpus.conflicts.joinToString(",")).append('\n')
        }
    }
}
