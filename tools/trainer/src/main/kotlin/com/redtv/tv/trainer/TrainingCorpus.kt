package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

/** 一行原始人工裁决（还没折叠） */
data class Ruling(val title: String, val year: String, val layer: String, val source: String)

/** 教材里的一条：一个归一标题 + 层 + 它背后折进来的行数与出处 */
data class CorpusRow(
    val normTitle: String,
    val title: String,
    val year: String,
    val layer: String,
    val rows: Int,
    val sources: String
)

data class Corpus(
    val positives: List<CorpusRow>,
    val negatives: List<CorpusRow>,
    val conflicts: List<String>
) {
    /** 层② 是"红而用户不收"，连坐风险最大；回测一旦证明它杀正样本，就退到这一版重训 */
    fun withoutLayer2(): Corpus = copy(negatives = negatives.filter { it.layer != TrainingCorpus.LAYER_2 })
}

/**
 * MOD-1 教材装配。负样本只有两份来源，都是逐条人工裁决，一个片名都不手抄：
 * `ruling_fixture.tsv` 的 `#purges`（历史清退批次）与 `labels.tsv`（2026-10-13 对答标注轮）。
 *
 * 路径全部相对仓库根（`train` 与 `test` 两个任务都把 workingDir 钉在 rootDir）。
 */
object TrainingCorpus {

    const val PATH_RULING = "app/src/test/resources/ruling_fixture.tsv"
    const val PATH_LABELS = "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
    const val PATH_DB = "app/src/main/assets/redtv.db"
    const val PATH_OUT = "app/src/test/resources/mod1_corpus.tsv"

    const val LAYER_POS = "pos"
    const val LAYER_1 = "neg1"
    const val LAYER_2 = "neg2"

    private const val PURGE_MARKER = "#purges"
    private const val V_NOTRED = "notred"
    private const val V_RED_REJECT = "red-reject"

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
                Ruling(cols[1], cols.getOrElse(2) { "" }, layerOf(VideoNormalizer.normTitle(cols[1])), "purge#${cols[0]}")
            }
            .toList()
    }

    /** 标注表：`pool⇥id⇥title⇥year⇥synmatch⇥verdict⇥note⇥labeled_at`，只吃 notred / red-reject */
    fun labelRulings(text: String): List<Ruling> = text.lineSequence()
        .map { it.trimEnd() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("pool") }
        .map { it.split('\t') }
        .filter { it.size >= 6 }
        .mapNotNull { c ->
            val verdict = c[5]
            val layer = when (verdict) {
                V_NOTRED -> LAYER_1
                V_RED_REJECT -> LAYER_2
                else -> null   // keep / wrong-work / form-reject：层③ 与"留着"的都不进教材
            } ?: return@mapNotNull null
            Ruling(c[2], c[3], layer, "label#${c[1]}:$verdict")
        }
        .toList()

    /** 折叠键 = 归一标题 + 层：只合"同一个名字的重复裁决"，不同年份的不同作品不并成一条 */
    fun fold(rulings: List<Ruling>): List<CorpusRow> {
        val out = LinkedHashMap<String, CorpusRow>()
        for (r in rulings) {
            val norm = VideoNormalizer.normTitle(r.title)
            if (norm.isEmpty()) continue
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

    /**
     * 读预置库活条目做正样本。**必须先复制到临时目录再开**：直接在 `assets` 里开库，
     * sqlite 会长出 `redtv.db-wal` / `redtv.db-shm`，Gradle 打 assets 时把它们一起塞进 APK（这坑踩过五次）。
     */
    fun readLiveTitles(assetDbPath: String = PATH_DB): List<Pair<String, String>> {
        val dir = Files.createTempDirectory("redtv-corpus").toFile()
        val copy = File(dir, "redtv.db")
        try {
            File(assetDbPath).copyTo(copy, overwrite = true)
            // 块体函数不会把末表达式的值自动返回，try/finally 更不行，这里必须显式 return
            // （finally 里的删临时副本照样执行，WAL 残骸不会留在 assets）。
            return DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
                c.createStatement().use { st ->
                    st.executeQuery(
                        "SELECT title, year FROM tb_video WHERE deleted = 0 AND status = 1 ORDER BY id"
                    ).let { rs ->
                        val out = ArrayList<Pair<String, String>>()
                        // year 列在库里可为 NULL，JDBC 取回的是 null 而不是空串，而 [VideoNormalizer.cleanYear]
                        // 的入参是非空 String（实测 NPE：Parameter specified as non-null is null），统一兜成空串。
                        while (rs.next()) out.add((rs.getString(1) ?: "") to (rs.getString(2) ?: ""))
                        out
                    }
                }
            }
        } finally {
            copy.delete()
            dir.delete()
        }
    }

    /** `overridePositives` 只给测试用：真冲突今天不存在，但护栏必须能被踩到 */
    fun build(overridePositives: List<Pair<String, String>>? = null): Corpus {
        val live = overridePositives ?: readLiveTitles()
        val positives = fold(live.map { (t, y) ->
            Ruling(t, y, LAYER_POS, "asset:live:${VideoNormalizer.cleanYear(y) ?: "无年"}")
        })
        val negatives = fold(
            purgeRulings(File(PATH_RULING).readText()) + labelRulings(File(PATH_LABELS).readText())
        )
        // 撞名口径 = 归一标题 + 年份（brief 正文只比题名，与它自己的锚点数字冲突，实测取与此一致的那条）：
        // 2026-10-13 的今天，196 条负样本与 871 个活条目题名按"只比题名"相撞 26 组，逐组核对**两侧年份都非空且互不相同**
        // （悬崖 判非红 2021 / 库内 2012；一触即发、秋蝉、太行山上、子夜、理发师……），全是"同名不同年的不同作品"，
        // 按项目既有裁定「年异都非空的版本对不连坐」它们不是同一部片，护栏不该动它们。
        // 若按只比题名执行，今天就会连带剔掉 26 条正样本 + 26 条负样本（含 3 条 red-reject 里的 2 条），
        // 锚点 871/196/172/24 全变 845/170/148/22 —— 教材数字是契约，所以改的是这一行判据，不是数字。
        val posKeys = positives.mapTo(LinkedHashSet()) { "${it.normTitle}|${it.year}" }
        val conflicts = negatives.filter { "${it.normTitle}|${it.year}" in posKeys }
            .map { it.normTitle }.distinct().sorted()
        if (conflicts.isEmpty()) return Corpus(positives, negatives, conflicts)
        // 口径演化的边缘条目教材不吃：两边都剔，报告里列清单与出处
        return Corpus(
            positives = positives.filterNot { it.normTitle in conflicts },
            negatives = negatives.filterNot { it.normTitle in conflicts },
            conflicts = conflicts
        )
    }

    /** 派生表：训练用的实际输入，明文可 diff。**改教材 = 改裁决源再重跑，不手改这张表** */
    fun toTsv(corpus: Corpus): String = buildString {
        append("# MOD-1 教材派生表：由 :tools:trainer:train 从两份人工裁决源派生，勿手改\n")
        append("# 正样本=预置库活条目(879) 层neg1=内容非红 层neg2=红而用户不收 rows=折叠进来的裁决行数\n")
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
