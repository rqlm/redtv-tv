package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias Finding = GeneratedHygiene.Finding

class GeneratedHygieneTest {

    private val md5Ok = "0000000000000000000000000000000a"

    /** 双通道默认夹具：t/d 各 1 片、层② 退出、meta 读数字字与代码常量对齐，`自洽的五件` 才立得住 */
    private fun modelText(
        pos: Int = 3, neg1: Int = 2, neg2: Int = 0, threshold: String = "1.01",
        featureCount: Int = 2, tCount: Int = 1, dCount: Int = 1,
        domain: String = "title_ngram+desc_ngram", version: String = "2",
        descMax: Int = FilterFeatures.DESC_MAX_CHARS, descMin: Int = FilterFeatures.DESC_MIN_CHARS,
        excludedPos: Int = TrainingCorpus.EXCLUDED_POSITIVES.size,
        dPos: Int = 1, dNeg: Int = 1, gatedT: Int = 0, gatedD: Int = 0,
        enterT: Int = 0, enterD: Int = 0,
        weights: String = "t:总裁\t1.5\t# neg=2 pos=0\nd:长桥\t1.25\t# neg=1 pos=0\n"
    ) = buildString {
        append("# redtv MOD-1 本地过滤模型（:tools:trainer:train 生成，勿手改）\n")
        append("model_version=$version\nfeature_domain=$domain\n")
        append("pos_count=$pos\nneg1_count=$neg1\nneg2_count=$neg2\n")
        append("excluded_pos_count=$excludedPos\nd_pos_count=$dPos\nd_neg_count=$dNeg\n")
        append("neg0_gated_out_t=$gatedT\nneg0_gated_out_d=$gatedD\n")
        append("neg0_would_enter_t=$enterT\nneg0_would_enter_d=$enterD\n")
        append("desc_max_chars=$descMax\ndesc_min_chars=$descMin\n")
        append("t_feature_count=$tCount\nd_feature_count=$dCount\n")
        append("feature_count=$featureCount\nblock_threshold=$threshold\n")
        append(FilterModel.WEIGHTS_MARKER).append('\n')
        append(weights)
    }

    private fun corpusText(pos: Int = 3, neg1: Int = 2, neg2: Int = 0) = buildString {
        append("# 教材派生表\n")
        append("layer\tnorm_title\ttitle\tyear\trows\tsources\n")
        repeat(pos) { append("pos\tt$it\t题名$it\t2020\t1\tasset:live:2020\n") }
        repeat(neg1) { append("neg1\tn$it\t非红$it\t2019\t1\tlabel#2\n") }
        repeat(neg2) { append("neg2\tr$it\t不收$it\t2018\t1\tlabel#3\n") }
    }

    private fun reportText(
        pos: Int = 3, neg1: Int = 2, neg2: Int = 0, md5: String = md5Ok, bytes: Int = 999,
        features: Int = 2, dPos: Int = 1, dNeg: Int = 1, includeDCover: Boolean = true,
        /** §3 路由表与「纳入但不达标」行：默认自洽（走 d + 走 t = 集合总数；走 d + 不达标 = d 纳入数） */
        routePosD: Int = 1, routePosT: Int = pos - routePosD,
        routeNeg1D: Int = 1, routeNeg1T: Int = neg1 - routeNeg1D,
        shortPos: Int = dPos - routePosD, shortNeg1: Int = dNeg - routeNeg1D,
        includeRouteLine: Boolean = true,
        /** §6 被资格闸丢弃的候选数（默认与夹具 meta 的 neg0_gated_out_* 同为 0） */
        gatedT: Int = 0, gatedD: Int = 0, includeGatedLine: Boolean = true,
        /** §6「不加闸就会占出货名额」那一段（默认与夹具 meta 的 neg0_would_enter_* 同为 0） */
        enterT: Int = 0, enterD: Int = 0, includeEnterLine: Boolean = true
    ) = buildString {
        append("# MOD-1 回测报告\n\n## 1. 教材规模\n\n")
        append("| 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |\n|---|---|---|---|\n")
        append("| 正 | 预置库活条目 | $pos | 879 |\n")
        append("| 负 | ① 内容非红 | $neg1 | 186 |\n")
        append("| 负 | ② 红而用户不收 | $neg2 | 34 |\n")
        if (includeDCover) append("d 通道覆盖：正 **$dPos** / 负 **$dNeg**。\n")
        append("\n## 3. 通道路由与教材覆盖\n\n")
        append("| 集合 | 走简介通道 | 走题名通道 |\n|---|---|---|\n")
        append("| 教材正样本 | $routePosD | $routePosT |\n")
        append("| 教材层① | $routeNeg1D | $routeNeg1T |\n")
        if (includeRouteLine) {
            append("- 纳入 d 训练但路由不达标（有效字数 < ${FilterFeatures.DESC_MIN_CHARS}）：")
            append("正 **$shortPos** 行 / 层① **$shortNeg1** 行\n")
        }
        append("\n## 4. 留出集表现（模型没见过留出条目）\n\n")
        append("| 阈值 | 误杀留出正样本 | 拦下留出负样本 |\n|---|---|---|\n| 0.90 | 0 | 1/2 |\n")
        append("\n## 5. 权重最高的 20 个片段\n\n")
        append("\n## 6. support 直方图（负命中数 → 片段个数，按通道分列）\n\n")
        if (includeGatedLine) {
            append("- 被资格闸丢弃的 neg=0 候选片段：t **$gatedT** 片 / d **$gatedD** 片\n")
        }
        if (includeEnterLine) {
            append("- 其中**没有这道闸就会占住出货名额**的那一段：t **$enterT** 片 / d **$enterD** 片\n")
        }
        append("## 7. 模型文件\n\n")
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

    // ---- 双通道新检查：每条正负配对（夹具默认全绿，逐条打破一次当场红）----

    @Test
    fun `d 片被写成 t 片（前缀丢失）会让 t 分项与实际不符`() {
        // 两片都挂 t: → meta 说 t 1 d 1，实际 t: 有 2 片，前缀丢失在这条上露头
        val f = GeneratedHygiene.check(
            input(modelText = modelText(weights = "t:总裁\t1.5\t# n=2 p=0\nt:长桥\t1.25\t# n=1 p=0\n"))
        )
        assertTrue("要点名 t_feature_count 与实际不符：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("t_feature_count") })
    }

    @Test
    fun `t 加 d 不等于实际片数就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(tCount = 3, dCount = 5)))
        assertTrue("要点名 t+d≠片数：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("实际片数") })
    }

    @Test
    fun `层② 进教材就是致命`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(neg2 = 1)))
        assertTrue("要点名层②：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("层② 不许进教材") })
    }

    @Test
    fun `feature_domain 不对就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(domain = "title_ngram")))
        assertTrue("要点名 feature_domain：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("feature_domain") })
    }

    @Test
    fun `model_version 不是 2 就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(version = "1")))
        assertTrue("要点名 model_version：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("model_version") })
    }

    @Test
    fun `desc 常量与代码不符就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(descMax = 999)))
        assertTrue("要点名 desc_max_chars：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("desc_max_chars") })
    }

    @Test
    fun `excluded_pos_count 与剔除清单不符就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(excludedPos = TrainingCorpus.EXCLUDED_POSITIVES.size + 1)))
        assertTrue("要点名 excluded_pos_count：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("excluded_pos_count") })
    }

    @Test
    fun `报告缺 d 通道覆盖两数就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(includeDCover = false)))
        assertTrue("要点名 d 通道覆盖：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("d 通道覆盖") })
    }

    @Test
    fun `报告 d 正覆盖与 meta 不符就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(dPos = 9)))
        assertTrue("要点名 d 正覆盖不符：${f.map { it.problem }}",
            f.any { it.fatal && it.problem.contains("d 正覆盖") })
    }

    /**
     * 实盘锚点：这些读数从 TrainingCorpus 与模型自身派生，绝不再手抄五个数（R27，与 R23 同源）
     */
    @Test
    fun `真仓库的读数由教材与模型自派生`() {
        val modelFile = trainerRepoFile("app", "src", "main", "assets", "filter_model.txt")
        val model = FilterModel.parse(modelFile.readText(Charsets.UTF_8))
        val corpus = TrainingCorpus.build()
        // 教材侧读数现场数出来，meta 只是抄一份——两处必须同源
        assertEquals(corpus.positives.size, model.meta.getValue("pos_count").toInt())
        assertEquals(corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 }, model.meta.getValue("neg1_count").toInt())
        // 层② 已退出教材：meta 必须是 0，且教材里也不许有层②
        assertEquals(0, model.meta.getValue("neg2_count").toInt())
        assertEquals(0, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 })
        // 片数：meta 的 t/d 分项之和 == 实际片数 == 各自前缀计数
        val t = model.meta.getValue("t_feature_count").toInt()
        val d = model.meta.getValue("d_feature_count").toInt()
        assertEquals(model.weights.size, t + d)
        assertEquals(model.weights.keys.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }, t)
        assertEquals(model.weights.keys.count { it.startsWith(FilterFeatures.DESC_PREFIX) }, d)
        // 体积从文件实测，且必须落在预算内（不再抄 46099）
        assertEquals(modelFile.readBytes().size.toLong(), modelFile.length())
        assertTrue("模型体积 ${modelFile.length()} 超出预算", modelFile.length() in 1..131072L)
        assertEquals(1.01, model.blockThreshold, 1e-9)
    }

    // ---- 修复轮 1（用户裁定 A/B）新增的语义判据：每条都配负向用例，全部从模型/meta 自派生 ----

    /** 裁定 B 的不变量：随包模型的权重区一片 `neg=0` 都不许有（判据是语义的，不是"必须等于 33"那种钉） */
    @Test
    fun `权重区出现 neg 零片段就报（裁定 B 的资格闸）`() {
        val f = GeneratedHygiene.check(
            input(
                modelText = modelText(
                    featureCount = 3, tCount = 2, dCount = 1,
                    weights = "t:总裁\t1.5\t# neg=2 pos=0\nd:长桥\t1.25\t# neg=1 pos=0\nt:游击\t0.3830\t# neg=0 pos=1\n"
                ),
                reportText = reportText(features = 3)
            )
        )
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal)
        assertTrue("要点名 neg=0 与那片片段：${f[0].problem}",
            f[0].problem.contains("neg=0") && f[0].problem.contains("t:游击"))
    }

    /** `neg=10` 不是 `neg=0`：这条防住把子串当数字匹配的粗判据（也证明上一条不是巧合红） */
    @Test
    fun `neg 十的片段不许被误判成 neg 零`() {
        val f = GeneratedHygiene.check(
            input(
                modelText = modelText(
                    pos = 3, neg1 = 12,
                    weights = "t:总裁\t1.5\t# neg=10 pos=0\nd:长桥\t1.25\t# neg=1 pos=0\n"
                ),
                reportText = reportText(neg1 = 12)
            )
        )
        assertTrue("不该报 neg=0：${f.map { it.problem }}", f.none { it.problem.contains("neg=0") })
    }

    /** 裁定 A 的可见性：§3 的走 d + 走 t 必须等于该集合总数（meta 的 pos_count/neg1_count） */
    @Test
    fun `报告 3 节走 d 加走 t 不等于集合总数就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(routePosT = 9)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("教材正样本"))
    }

    @Test
    fun `报告 3 节层① 路由两格加不对就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(routeNeg1T = 9)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("教材层①"))
    }

    /** 「纳入但不达标」那行必须是 meta 的 d 纳入数减去实际走 d 数，否则就是手抄的数 */
    @Test
    fun `报告 3 节纳入但不达标与 meta 不自洽就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(shortPos = 3)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("纳入 d 训练但路由不达标"))
    }

    @Test
    fun `报告 3 节缺纳入但不达标那行就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(includeRouteLine = false)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("纳入 d 训练但路由不达标"))
    }

    /** §6 的被闸门丢弃候选数与模型 meta 同源：两处任一处手改都会当场对不上 */
    @Test
    fun `报告 6 节的 neg 零候选数与 meta 不符就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(gatedT = 5)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("被资格闸丢弃"))
    }

    @Test
    fun `报告 6 节缺 neg 零候选数那行就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(includeGatedLine = false)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("被资格闸丢弃"))
    }

    /** 「不加闸就会占住出货名额」那一段才是裁定 B 点名的题名指纹量级，同样必须与 meta 同源 */
    @Test
    fun `报告 6 节不加闸会出货片数与 meta 不符就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(enterT = 33)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("出货名额"))
    }

    @Test
    fun `报告 6 节缺不加闸会出货那行就报`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(includeEnterLine = false)))
        assertEquals("只该报这一条：${f.map { it.problem }}", 1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("出货名额"))
    }

    /** meta 少这两个键本身也要点名（否则报告与 meta 同时缺失时无人报错） */
    @Test
    fun `模型 meta 缺裁定 B 的可见性读数就报`() {
        val f = GeneratedHygiene.check(
            input(modelText = modelText().replace("neg0_would_enter_t=0\nneg0_would_enter_d=0\n", ""))
        )
        assertTrue("要点名 meta 缺读数：${f.map { it.problem }}", f.any { it.problem.contains("neg0_would_enter") })
    }
}
