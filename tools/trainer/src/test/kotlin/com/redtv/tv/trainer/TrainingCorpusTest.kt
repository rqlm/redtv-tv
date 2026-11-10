package com.redtv.tv.trainer

import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 教材的每一条都是**人工裁决**，这条测试钉住四件事：
 * ① 分层判据只看军旅/年代两张词表（不看 classify 的整体结论）；
 * ② 只吃两份既有裁决源，不手抄片名；
 * ③ 规模数字是探针——教材哪天悄悄变了，这里先红；
 * ④ 后来的翻案写在现行裁决源（labels.tsv）里，靠 keep 否决去撤历史快照（ruling_fixture.tsv）的负样本，
 *    快照本身一条不许回写：它是 258 条批次与 `RedLinePurgeMigration.PURGES` 对账的底账。
 */
class TrainingCorpusTest {

    private val rulingText = File(TrainingCorpus.PATH_RULING).readText()
    private val labelText = File(TrainingCorpus.PATH_LABELS).readText()

    @Test
    fun `军旅与年代词表命中即层二 其余落层一`() {
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("反恐特战队之猎影")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("号手就位网络版")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("蓝军出击")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("山海情")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("右玉和她的县委书记们")))
        // 内容非红的三行：黑帮、网文短剧、宫斗
        assertEquals(TrainingCorpus.LAYER_1, TrainingCorpus.layerOf(VideoNormalizer.normTitle("谢文东第三季")))
        assertEquals(TrainingCorpus.LAYER_1, TrainingCorpus.layerOf(VideoNormalizer.normTitle("同学两亿岁")))
        assertEquals(TrainingCorpus.LAYER_1, TrainingCorpus.layerOf(VideoNormalizer.normTitle("慈禧外传")))
    }

    @Test
    fun `清退表实测 111 行 层二 23 行 层一 88 行`() {
        // 夹具是 2026-10-12 那批 258 条裁决的**历史快照**，一条都不许因为后来的翻案被删掉：
        // 《海棠依旧》2004（purge#1492）由用户 10-22 判「留」，撤销走 labels.tsv 的 keep 否决（见下面两条），
        // 不碰快照——快照一改，`RulingTablesFixtureTest` 对账的就是一个被回写过历史的表。
        val rows = TrainingCorpus.purgeRulings(rulingText)
        assertEquals(111, rows.size)
        assertEquals(23, rows.count { it.layer == TrainingCorpus.LAYER_2 })
        assertEquals(88, rows.count { it.layer == TrainingCorpus.LAYER_1 })
    }

    @Test
    fun `标注表只吃 notred 与 red-reject 其余一律不进`() {
        // 台账里只有这两类进教材：keep/form-reject/wrong-work 一律不吃
        // 10-28 MOD-1 裁决副本并回主树（479 条）后：notred 116 / red-reject 26 ⇒ 142 条
        val rows = TrainingCorpus.labelRulings(labelText)
        assertEquals(142, rows.size)
        assertEquals(116, rows.count { it.layer == TrainingCorpus.LAYER_1 })
        assertEquals(26, rows.count { it.layer == TrainingCorpus.LAYER_2 })
    }

    @Test
    fun `同一归一标题的重复裁决折成一条并计数`() {
        val folded = TrainingCorpus.fold(
            listOf(
                Ruling("山海情", "2021", TrainingCorpus.LAYER_2, "purge#1501"),
                Ruling("山海情", "\\N", TrainingCorpus.LAYER_2, "purge#1700"),
                Ruling("谢文东第三季", "2014", TrainingCorpus.LAYER_1, "purge#1345")
            )
        )
        assertEquals(2, folded.size)
        val shanhai = folded.first { it.normTitle == "山海情" }
        assertEquals(2, shanhai.rows)
        assertTrue(shanhai.sources.contains("+"))
        // 同族不同季不是重复行：六条《谢文东》是用户点过名的六条不同墓碑，折叠不去碰它们
        assertEquals(1, folded.first { it.normTitle == "谢文东第三季" }.rows)
    }

    @Test
    fun `同名不同年的两部剧折成一条 教材宁可少一条证据不多数一个名字`() {
        // labels.tsv 里《一触即发》2024 与 2010 是两部都判非红的不同作品，折叠只留一条
        val labeled = TrainingCorpus.fold(TrainingCorpus.labelRulings(labelText))
        val yichujifa = labeled.first { it.normTitle == "一触即发" }
        assertEquals(2, yichujifa.rows)
        assertEquals(TrainingCorpus.LAYER_1, yichujifa.layer)
    }

    @Test
    fun `真实两份裁决源折叠后：清退段 106 条 否决后 105 条 标注段 137 条`() {
        val purge = TrainingCorpus.fold(TrainingCorpus.purgeRulings(rulingText))
        assertEquals(106, purge.size)
        assertEquals(21, purge.count { it.layer == TrainingCorpus.LAYER_2 })
        assertEquals(5, purge.count { it.rows > 1 })
        val vetted = TrainingCorpus.fold(
            TrainingCorpus.applyKeepVeto(TrainingCorpus.purgeRulings(rulingText), TrainingCorpus.keepRulings(labelText))
        )
        assertEquals(105, vetted.size)
        assertTrue("keep 否决必须精确到题名+年份，整段清退不能凭空少第二行", purge.size - vetted.size == 1)
        // 标注段：142 条原始裁决折成 137 条（5 组同名不同年各折掉一条）
        val labeled = TrainingCorpus.fold(TrainingCorpus.labelRulings(labelText))
        assertEquals(137, labeled.size)
        assertEquals(5, labeled.count { it.rows > 1 })
    }

    /**
     * 撤销一条清退负样本的正确形状：用户后来的「留」写在 labels.tsv（现行裁决源），
     * 由 [TrainingCorpus.applyKeepVeto] 去否决 `ruling_fixture.tsv`（历史快照）里同名**且同年**的那行。
     * 合成用例钉三件事：同年才否决、别的年份不动、别的名不动。
     */
    @Test
    fun `keep 只否决同名同年的清退行 别的年份与别的名一律不动`() {
        val purges = listOf(
            Ruling("海棠依旧", "2004", TrainingCorpus.LAYER_1, "purge#1492"),
            Ruling("海棠依旧", "2016", TrainingCorpus.LAYER_1, "purge#1251"),
            Ruling("海棠依旧故事", "2004", TrainingCorpus.LAYER_1, "purge#1252"),
            Ruling("慈禧外传", "1986", TrainingCorpus.LAYER_1, "purge#1300")
        )
        val keeps = listOf(Ruling("海棠依旧", "2004", "", "label#D02:keep"))
        val left = TrainingCorpus.applyKeepVeto(purges, keeps)
        assertEquals(listOf("purge#1251", "purge#1252", "purge#1300"), left.map { it.source })
        // 没有 keep 时原样返回，一条都不该动（防止否决集合为空时的实现把表清空）
        assertEquals(purges, TrainingCorpus.applyKeepVeto(purges, emptyList()))
    }

    @Test
    fun `同一年既判留又判死就是裁决源自相矛盾 当场报错点名两处`() {
        // 否决只跨文件生效（labels 撤清退表）；同一个文件里同名同年既 keep 又 notred 是用户自己的矛盾，
        // 让 build 静默选一边等于替用户改裁决，必须报错。
        val negatives = listOf(Ruling("海棠依旧", "2004", TrainingCorpus.LAYER_1, "label#C9:notred"))
        val keeps = listOf(Ruling("海棠依旧", "2004", "", "label#D02:keep"))
        val e = assertThrows(IllegalArgumentException::class.java) {
            TrainingCorpus.applyKeepVeto(negatives, keeps)
        }
        assertTrue("报错要点名被判死的出处：${e.message}", e.message!!.contains("label#C9:notred"))
        assertTrue("报错要点名判留的出处：${e.message}", e.message!!.contains("label#D02:keep"))
    }

    @Test
    fun `真实裁决源上 keep 只撤掉 purge 1492 那一条 负样本总数仍是 194（层② 退出后）`() {
        val purges = TrainingCorpus.purgeRulings(rulingText)
        val vetoed = TrainingCorpus.applyKeepVeto(purges, TrainingCorpus.keepRulings(labelText))
        assertEquals(listOf("purge#1492"), purges.filterNot { it in vetoed }.map { it.source })
        assertEquals(110, vetoed.size)
        val corpus = TrainingCorpus.build()
        assertEquals(194, corpus.negatives.size)
        assertTrue("否决掉了就不该再以任何年份出现", corpus.negatives.none { it.normTitle == "海棠依旧" })
    }

    @Test
    fun `正反标题撞上时两边都不进教材 并留出处`() {
        val corpus = TrainingCorpus.build()
        // 实测今天没有撞名；撞上时的行为由这个合成用例证明
        assertTrue(corpus.conflicts.isEmpty())
        // 《慈禧外传》实为清退表里的层① 负样本：把它冒充成正样本塞进去，就必须两侧同剔
        val tainted = TrainingCorpus.build(overridePositives = listOf("慈禧外传" to "1986"))
        assertEquals(listOf("慈禧外传"), tainted.conflicts)
        assertTrue(tainted.positives.isEmpty())
        assertTrue(tainted.negatives.none { it.normTitle == "慈禧外传" })
    }

    @Test
    fun `同名但年份都非空且互不相同 不连坐 两条各自留在自己那侧`() {
        // 裁定「年异**都非空**的版本对不连坐」的正向守卫：清退表里的《慈禧外传》是 1986 年的层①负样本，
        // 塞一个 1990 年的同名正样本进去，两侧年份都非空且互不相同 → 不是同一部片，护栏一条都不许动。
        // 剔除一旦退回"按题名连坐"（brief 原文的 filterNot { normTitle in conflicts }），
        // 这里就会看到 conflicts 非空、正样本被清空、负样本少一条，三条断言一起红。
        val corpus = TrainingCorpus.build(overridePositives = listOf("慈禧外传" to "1990"))
        assertTrue(corpus.conflicts.isEmpty())
        assertEquals(1, corpus.positives.count { it.normTitle == "慈禧外传" })
        assertEquals(1, corpus.negatives.count { it.normTitle == "慈禧外传" })
        assertEquals(194, corpus.negatives.size)
    }

    @Test
    fun `一侧空年即算撞上 只剔这一对 其余条目一条不动`() {
        // 反方向的守卫：既有裁定只豁免"两侧都有年份且互不相同"，一侧空年就没法证明不是同一部，
        // 按红线（教材里不许留下自相矛盾的证据）必须算冲突；而剔除必须精确到撞上的那一对。
        // 原用例第三行（LAYER_2 的 2001 同名负样本）不能留下，原因是「层② 退出教材」，
        // 不是 fold 合并——fold 键是「归一题名+层」，不同层根本不会折到一起。
        // 「不连坐」的正向守卫由上面《慈禧外传》1986/1990 那条用例承担。
        val corpus = TrainingCorpus.build(
            overridePositives = listOf("撞名空年测试" to "1986", "无关题名测试" to "1990"),
            overrideNegatives = listOf(
                // 正样本 1986、负样本空年（`\N` 与真实裁决源同形）→ 撞上
                Ruling("撞名空年测试", "\\N", TrainingCorpus.LAYER_1, "syn:空年侧"),
                Ruling("另一题名测试", "1986", TrainingCorpus.LAYER_1, "syn:无关侧")
            )
        )
        assertEquals(listOf("撞名空年测试"), corpus.conflicts)
        // 撞上的那一对：正负两侧各只剔掉这一行
        assertEquals(0, corpus.positives.count { it.normTitle == "撞名空年测试" })
        assertEquals(0, corpus.negatives.count { it.normTitle == "撞名空年测试" })
        // 无关条目一条都不许被牵连
        assertEquals(1, corpus.positives.count { it.normTitle == "无关题名测试" })
        assertEquals(1, corpus.negatives.count { it.normTitle == "另一题名测试" })
        assertEquals(1, corpus.positives.size)
        assertEquals(1, corpus.negatives.size)
    }

    @Test
    fun `教材裁决源的坏数据行当场报错 点名到文件与行号`() {
        // 注释行/空行/表头不是数据行，照旧跳过；数据行一旦残缺（手改删了列、题名归一为空），
        // 必须当场报错并指到"哪个文件第几行"，不能静默丢样本后再靠教材数字对不上去反查。
        val header = "pool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at\n"
        val goodRow = "C\t1\t正常测试甲\t2001\t同\tnotred\t人工裁决\t2026-10-13T11:00\n"

        val truncated = header + goodRow + "C\t2\t被删列测试乙\t2002\t同\n"
        val e = assertThrows(IllegalArgumentException::class.java) {
            TrainingCorpus.labelRulings(truncated, "docs/合成标注表.tsv")
        }
        assertTrue("报错要指到文件：${e.message}", e.message!!.contains("docs/合成标注表.tsv"))
        assertTrue("报错要指到第 3 行：${e.message}", e.message!!.contains("第 3 行"))

        val blankTitle = header + goodRow + "C\t3\t\t2003\t同\tnotred\t人工裁决\t2026-10-13T11:00\n"
        val e2 = assertThrows(IllegalArgumentException::class.java) {
            TrainingCorpus.labelRulings(blankTitle, "docs/合成标注表.tsv")
        }
        assertTrue("报错要指到第 3 行：${e2.message}", e2.message!!.contains("第 3 行"))

        // 折叠这一步同样不许悄悄丢掉没有题名的裁决
        val e3 = assertThrows(IllegalArgumentException::class.java) {
            TrainingCorpus.fold(listOf(Ruling("——", "2004", TrainingCorpus.LAYER_1, "syn:无题名")))
        }
        assertTrue("报错要带出处：${e3.message}", e3.message!!.contains("syn:无题名"))

        // 正常行照旧全部吃进来
        assertEquals(1, TrainingCorpus.labelRulings(header + goodRow).size)
    }

    @Test
    fun `正样本是 872 活行里剔除 8 部后折叠成 857 组`() {
        val live = TrainingCorpus.readLiveTitles()
        assertEquals("活行总数（未剔除）", 872, live.size)
        val corpus = TrainingCorpus.build()
        assertEquals("剔除 8 行后的活行", 864, corpus.liveTitles)
        assertEquals("剔除行数", 8, corpus.excludedPos)
        assertEquals("折叠后的正样本组", 857, corpus.positives.size)
        assertEquals("层①", 194, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 })
        assertEquals("层② 不进教材", 0, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 })
        assertEquals("层② 退出计数", 47, corpus.excludedNeg2)
        assertEquals(194, corpus.negatives.size)
        assertTrue("活行快照要带全部 872 条（含被剔除的）", corpus.liveRows.size == 872)
    }

    @Test
    fun `8 部剔除按年份作用域：面具 2018 仍在正样本里`() {
        val titles = TrainingCorpus.build().positives.map { it.title }
        assertTrue(titles.any { it == "面具" })
        val maskYears = TrainingCorpus.build().positives.filter { it.title == "面具" }.map { it.year }
        assertEquals("面具只剩 2018（2002 被剔、2018 留下）", listOf("2018"), maskYears)
    }

    @Test
    fun `正样本折叠取最长简介 同长保留先出现 年份字段来自首行`() {
        val rows = listOf(
            LiveRow("简介折叠测试", "2001", "短的"),
            LiveRow("简介折叠测试", "2002", "先出现的最长简介"),
            LiveRow("简介折叠测试", "2003", "后出现的最长简介"),
        )
        val one = TrainingCorpus.foldLive(rows).single()
        assertEquals(3, one.rows)
        assertEquals("同长取先出现", "先出现的最长简介", one.synopsis)
        // 第二/三行等长不同文，`>=` 会取到后一条，故这条断言钉住「同长取先出现」；
        // 而 year 来自折叠组的第一行（copy 只改 rows/sources/synopsis），与简介取自哪一行无关——
        // 这条断言钉的是 year 字段的来源。
        assertEquals("折叠组的 year 字段来自首行", "2001", one.year)
        assertEquals("简介折叠测试", one.title)
    }

    @Test
    fun `D 通道：正样本全部有简介，负样本只覆盖库里有简介的那批`() {
        val c = TrainingCorpus.build()
        assertEquals(c.positives.size, c.positives.count { it.synopsis.isNotBlank() })
        assertTrue("层① 至少 89 条有简介", c.negatives.count { it.synopsis.isNotBlank() } >= 89)
    }

    @Test
    fun `负样本简介按撞年取最长 同长取先出现 空简介与不撞年跳过`() {
        val row = CorpusRow("负样本简介测试", "负样本简介测试", "2010", TrainingCorpus.LAYER_1, 1, "label#1")
        val index = mapOf(
            "负样本简介测试" to listOf(
                AssetRow("负样本简介测试", "2010", "短", true),
                AssetRow("负样本简介测试", "2010", "最长的一条简介", true),
                AssetRow("负样本简介测试", "1999", "年份不撞且特别长的简介", true),
                AssetRow("负样本简介测试", "2010", "", true),
            )
        )
        val out = TrainingCorpus.attachSynopsis(listOf(row), index).single()
        assertEquals("同年候选里取最长，空简介与不撞年的更长简介都不算", "最长的一条简介", out.synopsis)

        // 同长：两条都撞年且非空，保留列表里先出现的那条（readAssetRows 已按 id 升序）
        val tieRow = CorpusRow("同长选取测试", "同长选取测试", "2010", TrainingCorpus.LAYER_1, 1, "label#2")
        val tieOut = TrainingCorpus.attachSynopsis(
            listOf(tieRow),
            mapOf(
                "同长选取测试" to listOf(
                    AssetRow("同长选取测试", "2010", "先出现的简介", true),
                    AssetRow("同长选取测试", "2010", "后出现的简介", true),
                )
            )
        ).single()
        assertEquals("同长时保留先出现的那条", "先出现的简介", tieOut.synopsis)
    }

    @Test
    fun `负样本简介没有可用候选时保持空串`() {
        val row = CorpusRow("空简介兜底测试", "空简介兜底测试", "2010", TrainingCorpus.LAYER_1, 1, "label#3")
        val out = TrainingCorpus.attachSynopsis(
            listOf(row),
            mapOf(
                "空简介兜底测试" to listOf(
                    AssetRow("空简介兜底测试", "1999", "年份不撞所以不采用的长简介", true),
                    AssetRow("空简介兜底测试", "2010", "", true),
                    AssetRow("空简介兜底测试", "2010", "   ", true),
                )
            )
        ).single()
        assertEquals("没有撞年且非空的简介时保持空串，不借用别的年份", "", out.synopsis)
    }

    @Test
    fun `派生表带剔除清单且仍是 6 列`() {
        val tsv = TrainingCorpus.toTsv(TrainingCorpus.build())
        assertTrue(tsv.contains("# 剔除正样本"))
        assertTrue(tsv.contains("上海风云(2004)"))
        assertTrue(tsv.contains("面具(2002)"))
        assertEquals(1, tsv.lines().count { it.startsWith("layer\t") })
        assertFalse(tsv.contains("\r"))
        // 「仍是 6 列」不能只写在用例名里：所有数据行（不含 # 注释与 layer 表头）必须恰好 6 列。
        val dataRows = tsv.lines().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("layer\t") }
        assertTrue(
            "派生表数据行必须仍是 6 列：${dataRows.firstOrNull()}",
            dataRows.isNotEmpty() && dataRows.all { it.split('\t').size == 6 }
        )
    }

    @Test
    fun `派生表写出来能读回 且标明是派生产物`() {
        val tsv = TrainingCorpus.toTsv(TrainingCorpus.build())
        val lines = tsv.trim().lines()
        assertTrue(lines[0].startsWith("# MOD-1 教材派生表"))
        assertTrue("层② 退出计数要写在头部", lines.any { it.startsWith("# 层② 退出教材：47 条") })
        assertFalse("层② 数据行不进派生表", lines.any { it.startsWith("neg2\t") })
        assertFalse(tsv.contains("\r"))
        assertEquals(1, lines.count { it.startsWith("layer\t") })
    }
}
