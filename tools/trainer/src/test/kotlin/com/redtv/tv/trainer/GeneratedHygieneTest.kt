package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias Finding = GeneratedHygiene.Finding

class GeneratedHygieneTest {

    private val md5Ok = "0000000000000000000000000000000a"

    private fun modelText(pos: Int = 3, neg1: Int = 2, neg2: Int = 1, threshold: String = "1.01", featureCount: Int = 2) =
        buildString {
            append("# redtv MOD-1 本地过滤模型（:tools:trainer:train 生成，勿手改）\n")
            append("pos_count=$pos\nneg1_count=$neg1\nneg2_count=$neg2\n")
            append("feature_count=$featureCount\nblock_threshold=$threshold\n")
            append(FilterModel.WEIGHTS_MARKER).append('\n')
            append("总裁\t1.5\t# neg=2 pos=0\n").append("长桥\t1.25\t# neg=1 pos=0\n")
        }

    private fun corpusText(pos: Int = 3, neg1: Int = 2, neg2: Int = 1) = buildString {
        append("# 教材派生表\n")
        append("layer\tnorm_title\ttitle\tyear\trows\tsources\n")
        repeat(pos) { append("pos\tt$it\t题名$it\t2020\t1\tasset:live:2020\n") }
        repeat(neg1) { append("neg1\tn$it\t非红$it\t2019\t1\tlabel#2\n") }
        repeat(neg2) { append("neg2\tr$it\t不收$it\t2018\t1\tlabel#3\n") }
    }

    private fun reportText(pos: Int = 3, neg1: Int = 2, neg2: Int = 1, md5: String = md5Ok, bytes: Int = 999, features: Int = 2) =
        buildString {
            append("# MOD-1 回测报告\n\n## 1. 教材规模\n\n")
            append("| 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |\n|---|---|---|---|\n")
            append("| 正 | 预置库活条目 | $pos | 879 |\n")
            append("| 负 | ① 内容非红 | $neg1 | 186 |\n")
            append("| 负 | ② 红而用户不收 | $neg2 | 34 |\n")
            append("\n## 4. 留出集表现（模型没见过留出条目）\n\n")
            append("| 阈值 | 误杀留出正样本 | 拦下留出负样本 |\n|---|---|---|\n| 0.90 | 0 | 1/2 |\n")
            append("\n## 5. 权重最高的 20 个片段\n\n## 7. 模型文件\n\n")
            append("- 体积：**$bytes B**（预算 131072 B）\n")
            append("- md5：**$md5**\n")
            append("- 特征数：$features，出厂 `block_threshold=1.01`（不可达＝阶段二关闭）\n")
        }

    private val ledgerOk = "pool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at\n" +
        "E\t1\t甲\t2020\t未比\tnotred\tnote\t2026-10-26T10:00\n" +
        "E\t2\t乙\t2021\t未比\tkeep\tnote\t2026-10-26T10:01\n"

    private fun historyOk(md5: String = md5Ok) =
        Retrain.HEADER + "\n" + Retrain.COLUMNS.mapIndexed { i, _ -> if (i == 1) md5 else if (i == 8) "0" else "1" }.joinToString("\t") + "\n"

    private fun input(
        modelText: String = modelText(),
        modelBytes: Int = 999,
        modelMd5: String = md5Ok,
        corpusText: String = corpusText(),
        corpusFresh: String? = corpusText(),
        reportText: String = reportText(),
        ledgerText: String = ledgerOk,
        purgeDisk: String? = ReviewPurgeTable.derive(listOf(TitleYearPair("甲", "2020"))),
        purgeDerived: String = ReviewPurgeTable.derive(listOf(TitleYearPair("甲", "2020"))),
        history: String? = historyOk()
    ) = GeneratedHygiene.Input(
        modelText, modelBytes, modelMd5, corpusText, corpusFresh, reportText, ledgerText, purgeDisk, purgeDerived, history
    )

    @Test
    fun `自洽的五件一个问题也没有`() {
        val f = GeneratedHygiene.check(input())
        assertEquals("不该有问题：\n" + GeneratedHygiene.format(f), emptyList<Finding>(), f)
    }

    @Test
    fun `报告 md5 与盘上模型不符就是致命`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(md5 = "11111111111111111111111111111111")))
        assertEquals(1, f.size)
        assertTrue(f[0].fatal)
        assertTrue("要点名报告：${f[0]}", f[0].file.contains("backtest.md") && f[0].problem.contains("md5"))
    }

    @Test
    fun `手改模型正样本数会让三处互校同时报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(pos = 4)))
        assertTrue("至少报出模型与报告、模型与教材两处：${f.map { it.problem }}", f.size >= 2)
        assertTrue(f.all { it.fatal })
    }

    @Test
    fun `阈值被改成 0点9 是致命（spec 12 点 2 不许动 block_threshold）`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(threshold = "0.9")))
        assertEquals(1, f.size)
        assertTrue(f[0].problem.contains("block_threshold"))
        assertTrue(f[0].fatal)
    }

    @Test
    fun `feature_count 与实际片数不符就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(featureCount = 777)))
        assertTrue(f.any { it.problem.contains("特征") && it.fatal })
    }

    @Test
    fun `派生表被手改是致命，差在哪一行要写出来`() {
        val tampered = ReviewPurgeTable.derive(listOf(TitleYearPair("甲", "2020"))).replace("甲", "丙")
        val f = GeneratedHygiene.check(input(purgeDisk = tampered))
        assertEquals(1, f.size)
        assertTrue(f[0].fatal && f[0].file.contains("review_purges.tsv"))
        assertTrue("要说第几行：${f[0].problem}", f[0].problem.contains("第 2 行"))
    }

    @Test
    fun `盘上没有派生表也报而不是跳过`() {
        val f = GeneratedHygiene.check(input(purgeDisk = null))
        assertEquals(1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("盘上没有派生表"))
    }

    @Test
    fun `教材落后于裁决只报过期不报手改也不拦开工`() {
        val f = GeneratedHygiene.check(input(corpusFresh = corpusText(neg1 = 3)))
        assertEquals(1, f.size)
        assertFalse("过期不是致命：$f", f[0].fatal)
        assertTrue(f[0].problem.contains("过期"))
    }

    @Test
    fun `教材重算不出来时不许冒充成过期`() {
        val f = GeneratedHygiene.check(input(corpusFresh = null))
        assertEquals(1, f.size)
        assertFalse(f[0].fatal)
        assertTrue("要写清是算不出来：${f[0].problem}", f[0].problem.contains("重算失败"))
    }

    @Test
    fun `历史表末行 md5 与盘上模型不符就是手改`() {
        val f = GeneratedHygiene.check(input(history = historyOk("22222222222222222222222222222222")))
        assertTrue(f.any { it.fatal && it.problem.contains("retrain_history") })
    }

    @Test
    fun `历史表还没生成不算问题`() {
        val f = GeneratedHygiene.check(input(history = null))
        assertEquals(emptyList<Finding>(), f)
    }

    @Test
    fun `台账多一个制表符按行号点名`() {
        // 多出的一列加在行尾：若加在中间，verdict 会被挤到第 6 格，坏列变成坏 verdict，
        // 这条用例就测不到「列数」本身了（G8 变异实测：`<` = `!=` 时用例照样绿）
        val bad = ledgerOk.replace("2026-10-26T10:00", "2026-10-26T10:00\tX")
        val p = GeneratedHygiene.ledgerProblems(bad)
        assertEquals(1, p.size)
        assertTrue("要带行号：$p", p[0].contains("第 2 行"))
    }

    @Test
    fun `台账 verdict 写错也要按行点名`() {
        val p = GeneratedHygiene.ledgerProblems(ledgerOk.replace("notred", "not-red"))
        assertEquals(1, p.size)
        assertTrue(p[0].contains("verdict"))
    }

    @Test
    fun `模型解析不了就停而不是继续吐一串假问题`() {
        val f = GeneratedHygiene.check(input(modelText = "这不是模型\n"))
        assertEquals("只报一条：$f", 1, f.size)
        assertTrue(f[0].fatal && f[0].file.contains("filter_model.txt"))
    }

    @Test
    fun `真仓库五件互校当前全绿`() {
        val root = trainerRepoRoot()
        val f = GeneratedHygiene.scan(root)
        assertEquals("盘上生成件不自洽：\n" + GeneratedHygiene.format(f), emptyList<Finding>(), f.filter { it.fatal })
    }

    /** 实盘锚点：这六个数是 2026-10-28 从文件里读出来的，不是抄 spec */
    @Test
    fun `真仓库的读数就是这几个数`() {
        val model = FilterModel.parse(trainerRepoFile("app", "src", "main", "assets", "filter_model.txt").readText(Charsets.UTF_8))
        assertEquals(864, model.meta.getValue("pos_count").toInt())
        assertEquals(194, model.meta.getValue("neg1_count").toInt())
        assertEquals(47, model.meta.getValue("neg2_count").toInt())
        assertEquals(1500, model.weights.size)
        assertEquals(1.01, model.blockThreshold, 1e-9)
        assertEquals(46099, trainerRepoFile("app", "src", "main", "assets", "filter_model.txt").length().toInt())
    }
}
