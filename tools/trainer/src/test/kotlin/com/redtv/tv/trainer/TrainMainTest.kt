package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `train` 出货前的两道纸面闸门：
 * ① 写出的模型必须能被推理侧**原样读回**（不只是阈值行对得上）；
 * ② 与上一版的差异段必须在校验阶段就成形——这一段里 `FilterModel.parse(previous)` 会抛，
 *    所以它绝不能落在任何一次写盘之后。
 */
class TrainMainTest {

    private val pos = listOf("亮剑", "地道战", "铁道游击队").map { FilterInput(it) }
    private val neg = listOf("总裁的替身新娘", "总裁在上", "宫斗风云").map { FilterInput(it) }

    private val meta = mapOf(
        "block_threshold" to "1.01", "model_version" to "1", "max_features" to "1500",
        // 裁定 B（2026-10-28）的可见性读数：报告 §6 的两行只能从这里派生，不许在代码里写死
        // gated_out_* = 被闸挡下的全部 neg=0 候选（长尾）；would_enter_* = 没闸就会占住出货名额的那一段
        "neg0_gated_out_t" to "7", "neg0_gated_out_d" to "0",
        "neg0_would_enter_t" to "3", "neg0_would_enter_d" to "0"
    )

    @Test
    fun `闸门放行推理侧读得回来的合格写出`() {
        val features = Learner.grow(pos, neg, LearnParams())
        val model = validateShipped(Learner.render(features, meta), features.size)
        assertEquals(FilterModel.DISABLED_THRESHOLD, model.blockThreshold, 1e-9)
        assertTrue(!model.blockingEnabled)
        assertEquals(features.size, model.weights.size)
    }

    /** 逗号小数点的 Locale 下权重行会被 parse 整片丢掉：闸门必须当场拦住，而不是静默出货空模型 */
    @Test
    fun `闸门拒绝推理侧读不回来的写出`() {
        val commaDecimal = buildString {
            append("block_threshold=1.01\n")
            append(FilterModel.WEIGHTS_MARKER).append('\n')
            append("总裁\t1,6094\t# neg=2 pos=0\n")
            append("宫斗\t1,2041\t# neg=1 pos=0\n")
        }
        assertEquals("样例本身就是读不回来的：0 片", 0, FilterModel.parse(commaDecimal).weights.size)
        assertThrows(IllegalStateException::class.java) { validateShipped(commaDecimal, 2) }
    }

    /** 可达阈值（阶段二被偷偷打开）同样不许过闸门 */
    @Test
    fun `闸门拒绝可达阈值的写出`() {
        val features = Learner.grow(pos, neg, LearnParams())
        val reachable = Learner.render(features, mapOf("block_threshold" to "0.90"))
        assertThrows(IllegalStateException::class.java) { validateShipped(reachable, features.size) }
    }

    @Test
    fun `首版没有上一版可比`() {
        val shipped = FilterModel.parse(Learner.render(Learner.grow(pos, neg, LearnParams()), meta))
        val text = previousDiffSection(null, shipped)
        assertTrue(text, text.contains("首版"))
    }

    /**
     * 这条分支此前从未执行过（每次生成报告时资产都不在盘上）。
     * 用合成的"上一版"走一遍：新增/移除/阈值三段都得印出来，且不抛。
     */
    @Test
    fun `上一版存在时差异行印得出来且不抛`() {
        val shipped = Learner.grow(pos, neg, LearnParams())
        val shippedModel = FilterModel.parse(Learner.render(shipped, meta))
        // 上一版 = 随包版去掉第一个片段、再加进两个今天没有的片段
        val olderFeatures = shipped.drop(1) +
            Feature("旧片段甲", 1.5, 4, 0) + Feature("旧片段乙", 0.8, 2, 1)
        val previous = Learner.render(olderFeatures, meta)

        val text = previousDiffSection(previous, shippedModel)

        assertTrue(text, text.contains("与上一版差异"))
        assertTrue(text, text.contains("新增 1 片"))
        assertTrue(text, text.contains("移除 2 片"))
        assertTrue(text, text.contains("- 新增：${shipped.first().fragment}"))
        assertTrue(text, text.contains("旧片段甲"))
        assertTrue(text, text.contains("旧片段乙"))
        assertTrue(text, text.contains("阈值 1.01 → 1.01"))
        // 旧版 md5 要印得出来（32 位十六进制），否则报告里的差异无从复核
        assertTrue(text, Regex("旧 md5 `[0-9a-f]{32}`").containsMatchIn(text))
    }

    /**
     * 差异段必须按**完整片段名**（带 t:/d: 前缀）做差集，不能 `substringAfter(':')` 把
     * `t:上海` 与 `d:上海` 并成一片——那样 §7 差异会系统性低估（旧口径这里报「新增 0」，零鉴别力）。
     */
    @Test
    fun `差异段按完整片段比较 t 与 d 不被并成一片`() {
        // 上一版只有题名片 t:上海，本版加了同名简介片 d:上海 ⇒ 必须点名"新增 1 片 d:上海"
        val previous = Learner.render(listOf(Feature("t:上海", 1.5, 4, 0)), meta)
        val shipped = FilterModel(
            mapOf("t:上海" to 1.5, "d:上海" to 1.2),
            FilterModel.DISABLED_THRESHOLD
        )
        val text = previousDiffSection(previous, shipped)
        assertTrue(text, text.contains("新增 1 片"))
        assertTrue("必须点名带前缀的新片：$text", text.contains("d:上海"))
    }

    /**
     * 上一版被手改/格式漂移时 `FilterModel.parse(previous)` 会抛。
     * 修好后这一步发生在**任何写盘之前**，所以抛出去仓库仍是干净状态；
     * 这里先把"它会抛、且只经由校验段抛"钉住。
     */
    @Test
    fun `上一版缺权重段时差异段当场抛错`() {
        val shipped = FilterModel.parse(Learner.render(Learner.grow(pos, neg, LearnParams()), meta))
        assertThrows(IllegalArgumentException::class.java) { previousDiffSection("手改过的坏文件", shipped) }
    }

    /** 上一版是空串（刚 `touch` 出来但没内容）也不能让 train 在半写状态下崩 */
    @Test
    fun `上一版是空文件时差异段抛错而不是写出空模型`() {
        val shipped = FilterModel.parse(Learner.render(Learner.grow(pos, neg, LearnParams()), meta))
        assertThrows(IllegalArgumentException::class.java) { previousDiffSection("", shipped) }
    }

    /**
     * 曲线必须把**每一个可达阈值**都印出来，包括恰好 1.00 那一行。
     * 「可达」不是嘴上说的：sigmoid 在 `z` 够大时取到恰好 1.0，所以 1.00 是个真会拦停的档位，
     * 不是「关到最大」的那一档。这一行不印出来，
     * 「误杀为零的行一条都没有」这类结论就无从当场核对。
     * 这一档实际打中几条随教材漂，用例里不写条数——逐档相等由 app 侧
     * `FilterModelShippedTest.回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等` 核。
     * 只有出厂 `DISABLED_THRESHOLD`（>1.0）不可达，它才该被单独标成「关闭」。
     */
    @Test
    fun `阈值曲线覆盖到满分档，只有出厂值不可达`() {
        val ths = thresholds()
        assertEquals("最后一行必须且只能是不可达的出厂值", FilterModel.DISABLED_THRESHOLD, ths.last(), 1e-9)
        assertEquals("倒数第二行是 1.00：sigmoid 取得到它，它就是可达档", 1.0, ths[ths.size - 2], 1e-9)
        assertTrue("出厂值之外不许有 >1.0 的行", ths.dropLast(1).all { it <= 1.0 })
        assertEquals("阈值行不许重复", ths.size, ths.distinct().size)
    }

    /**
     * 报告是人看的 markdown，也是一次重训就被整体重写的产物。
     * `[validateShipped]` 那种 Kotlin 引用写法印进去只会渲染成一对死方括号——
     * 名字要留着（读者得知道是哪道闸门在核对读回片数），方括号不许留。
     */
    @Test
    fun `报告里提到出货闸门但不留 markdown 死方括号`() {
        val report = minimalReport()
        assertTrue("报告得说清是哪道闸门：$report", report.contains("validateShipped"))
        assertTrue(
            "报告是人看的表，[validateShipped] 会被渲染成坏链接：$report",
            !report.contains("[validateShipped]")
        )
    }

    /**
     * 双通道报告的新读数一次钉齐：§1 剔除清单与 d 覆盖、§2 分数分布、§3 通道路由、§7 分通道与预算、
     * §9 d 通道残留小节（R25：只要有标题与条数，不写那段空逻辑）。
     */
    @Test
    fun `报告含双通道分数分布路由与 d 覆盖读数`() {
        val report = minimalReport()
        // §1 剔除清单 + d 覆盖（R23：剔除行数以 corpus 派生，不是写死 8）
        assertTrue(report, report.contains("剔除正样本（豆瓣已核实非红"))
        assertTrue(report, report.contains("d 通道覆盖：正 **"))
        // §2 分数分布：G0 靠这张表读恰好 1.00 / 恰好 0.50 两档
        assertTrue(report, report.contains("分数分布"))
        assertTrue(report, report.contains("恰好 1.00"))
        assertTrue(report, report.contains("恰好 0.50"))
        // §3 通道路由与教材覆盖
        assertTrue(report, report.contains("## 3. 通道路由与教材覆盖"))
        assertTrue(report, report.contains("走简介通道"))
        // §7 分通道片数与预算行
        assertTrue(report, report.contains("feature_domain=title_ngram+desc_ngram"))
        assertTrue(report, report.contains("预算：t `max_features=1500`"))
        // §9 d 通道残留小节（R25：标题 + 条数 + 理由，绝不写那段空逻辑）
        assertTrue(report, report.contains("参与 d 通道训练的条数"))
        // 报告正文不许出现渲染成死方括号的 Kotlin 引用
        assertFalse("报告不许留 [Kotlin引用] 死方括号", Regex("""\[\w+]\(`[^`]*`\)""").containsMatchIn(report))
    }

    /**
     * 裁定 A（2026-10-28）：d 通道「进训练」用 `synopsis.isNotBlank()`、「路由」用有效字数 ≥ 30，
     * 两把尺不同 ⇒ 有一批行进了 d 的 DF 统计却在推理侧永不走 d。差额**必须可见**，
     * 而且只能从 corpus 与实际路由计数派生：夹具里 2 条正样本有简介（纳入 2）、其中 1 条够 30 字
     * ⇒ 走 d 1 ⇒ 不达标 1；层① 只有 1 条简介、有效字数不够 ⇒ 纳入 1 / 走 d 0 ⇒ 不达标 1。
     */
    @Test
    fun `报告 3 节印出纳入 d 训练但路由不达标的行数`() {
        val report = descRoutingReport()
        assertTrue(report, report.contains("## 3. 通道路由与教材覆盖"))
        // 路由表本身：正样本 3 条 ⇒ 走 d 1 + 走 t 2；层① 1 条 ⇒ 走 d 0 + 走 t 1
        assertTrue("路由表现读：$report", Regex("\\| 教材正样本 \\| 1 \\| 2 \\|").containsMatchIn(report))
        assertTrue("路由表现读：$report", Regex("\\| 教材层① \\| 0 \\| 1 \\|").containsMatchIn(report))
        val m = Regex(
            "纳入 d 训练但路由不达标（有效字数 < ${FilterFeatures.DESC_MIN_CHARS}）：正 \\*\\*(\\d+)\\*\\* 行 / 层① \\*\\*(\\d+)\\*\\* 行"
        ).find(report)
        assertNotNull("§3 缺「纳入但不达标」那一行（裁定 A 要求可见）：$report", m)
        assertEquals("正侧不达标 = 纳入 2 − 走 d 1", "1", m!!.groupValues[1])
        assertEquals("层① 不达标 = 纳入 1 − 走 d 0", "1", m.groupValues[2])
    }

    /** §6 那行被闸门丢弃的候选数必须从模型 meta 派生（报告与 meta 同源，不是第二个数） */
    @Test
    fun `报告 6 节的 neg 零候选数从模型 meta 派生`() {
        val report = minimalReport()
        val m = Regex("被资格闸丢弃的 neg=0 候选片段：t \\*\\*(\\d+)\\*\\* 片 / d \\*\\*(\\d+)\\*\\* 片").find(report)
        assertNotNull("§6 缺被资格闸丢弃的候选数那行（裁定 B 要求可见）：$report", m)
        assertEquals(meta.getValue("neg0_gated_out_t"), m!!.groupValues[1])
        assertEquals(meta.getValue("neg0_gated_out_d"), m.groupValues[2])
    }

    /**
     * 裁定 B 点名的量是**题名指纹**：`neg=0 pos≥1` 且排在截断线以内（v2 里正好 33 片）。
     * 「被闸挡下的全部候选」是长尾（几千到几十万片），读不出这个量，所以 §6 第二行必须另印
     * 「没有这道闸就会占住出货名额」的片数，同样只能从 meta 派生。
     */
    @Test
    fun `报告 6 节的不加闸会出货片数也从模型 meta 派生`() {
        val report = minimalReport()
        val m = Regex("没有这道闸就会占住出货名额\\*\\*的那一段：t \\*\\*(\\d+)\\*\\* 片 / d \\*\\*(\\d+)\\*\\* 片")
            .find(report)
        assertNotNull("§6 缺「不加闸会占出货名额」那一行（裁定 B 要求可见）：$report", m)
        assertEquals(meta.getValue("neg0_would_enter_t"), m!!.groupValues[1])
        assertEquals(meta.getValue("neg0_would_enter_d"), m.groupValues[2])
    }

    /** 带 d 权重的报告夹具：路由是二选一，模型有 d 片才会去看有效字数 */
    private fun descRoutingReport(): String {
        val long = "平原作战纪实本片记述一支游击队在冀中平原挖地道打伏击炸桥的全过程纪实文学改编"
        val corpus = Corpus(
            positives = listOf(
                CorpusRow("甲剧", "甲剧", "2005", TrainingCorpus.LAYER_POS, 1, "test", long),
                CorpusRow("乙剧", "乙剧", "2006", TrainingCorpus.LAYER_POS, 1, "test", "都市甜宠"),
                CorpusRow("丙剧", "丙剧", "2007", TrainingCorpus.LAYER_POS, 1, "test")
            ),
            negatives = listOf(CorpusRow("丁剧", "丁剧", "2010", TrainingCorpus.LAYER_1, 1, "test", "都市甜宠")),
            conflicts = emptyList()
        )
        val features = Learner.grow(pos, neg, LearnParams())
        val model = FilterModel.parse(Learner.render(features, meta))
        val withDesc = FilterModel(
            model.weights + mapOf("d:平原" to 1.5, "d:作战" to 1.4, "d:游击" to 1.3, "d:纪实" to 1.2),
            model.blockThreshold,
            model.meta
        )
        return buildReport(
            corpus = corpus, shippedModel = withDesc, shipped = features, oosModel = withDesc,
            holdPos = emptyList(), holdNeg = emptyList(),
            size = 1000, digest = "0".repeat(32), previous = null,
            tCount = features.size, dCount = 0
        )
    }

    private fun minimalReport(): String {
        val features = Learner.grow(pos, neg, LearnParams())
        val model = FilterModel.parse(Learner.render(features, meta))
        return buildReport(
            corpus = Corpus(
                positives = listOf(CorpusRow("亮剑", "亮剑", "2005", TrainingCorpus.LAYER_POS, 1, "test")),
                negatives = neg.map { CorpusRow(it.title, it.title, "", TrainingCorpus.LAYER_1, 1, "test") },
                conflicts = emptyList()
            ),
            shippedModel = model,
            shipped = features,
            oosModel = model,
            holdPos = emptyList(),
            holdNeg = emptyList(),
            size = 1000,
            digest = "0".repeat(32),
            previous = null,
            tCount = features.count { it.fragment.startsWith("t:") },
            dCount = features.count { it.fragment.startsWith("d:") }
        )
    }
}
