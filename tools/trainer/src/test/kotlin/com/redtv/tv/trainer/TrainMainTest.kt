package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private val meta = mapOf("block_threshold" to "1.01", "model_version" to "1", "max_features" to "1500")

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
     * 「可达」不是嘴上说的：实测随包模型在正语料上有 4 条题名饱和到 1.0（见
     * `FilterModelShippedTest.正语料里确实有条目打到满分`），所以 1.00 会误杀那 4 条——
     * 它是个真会杀人的档位，不是"关到最大"的那一档。这一行不印出来，
     * 「误杀为零的行一条都没有」这类结论就无从当场核对。
     * 只有出厂 `DISABLED_THRESHOLD`（>1.0）不可达，它才该被单独标成"关闭"。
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
