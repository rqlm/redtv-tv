package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 用户 2026-10-21 逐条判「留 / 不留」的 36 条批次（池 D）与随包模型的读数门。
 *
 * 这批题名是**教材之外**的第三份口径：20 条「留」不在预置库活条目里（本批命中库内的 5 条全是墓碑），
 * 按 `TrainingCorpus.readLiveTitles()` 的 `deleted=0 AND status=1` 它们进不了正样本，
 * 所以只能当回测断言集；16 条「不留」由用户逐条点名拆成层①/层②进负样本。
 * 题名一律从 `labels.tsv` 现读，不在 Kotlin 里重抄一遍——改裁决源即改门，不会出现"表改了门还绿"。
 *
 * 三条门各有各的空转方式：
 * - 「不留全部离开 0.5 下界」是"训练真的跑过"的证据（旧模型对这批 unseen 题名恒停在 0.5，未重训必红）；
 * - 「端点」钉的是实跑分布，而它量出来的结论是**两栏重叠、分不开**（见那条自己的 KDoc）——
 *   这批裁决不能用来证明"有一档阈值能切开"，它给出的是"这一档不许开"的本批实据；
 * - 「出厂阈值 0 拦停」在 1.01 下**天生为真**（sigmoid 够不着），它只证明阶段二关闭，
 *   所以另配一条把阈值压到 0.0 看同一批照红的空转守卫——那条**不**证明模型有分辨力，
 *   也不替谁签字开拦停（取哪一档阈值仍由用户裁，见 `rulings.md` §1）。
 *
 * 另有一条翻案 A/B（`两条翻案的落点：一条到底、一条没到底`）：撤销负样本之后，《海棠依旧》当场掉回
 * 0.5 下界（没有别的负样本与它共用片段），而《恰同学少年》仍被《同学两亿岁》共用的「同学」顶在 0.9935——
 * **撤裁决撤不掉连坐**，这两条读数是同一轮重训里一对干净的正反对照。
 */
class FilterModelRulingBatchTest {

    private val assets by lazy {
        listOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
    }

    private val labelsFile by lazy {
        val rel = "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
        listOf(File(rel), File("../$rel")).firstOrNull { it.isFile }
            ?: error("找不到裁决源 $rel")
    }

    private fun shipped(): FilterModel =
        FilterModel.parse(File(assets, FilterModel.ASSET).readText(Charsets.UTF_8))

    private data class Ruling(val id: String, val title: String, val verdict: String)

    /** 池 D：注释/空行/表头/其他池跳过；列序同 `TrainingCorpus.labelRulings`（verdict 第 6 列） */
    private fun poolD(): List<Ruling> = labelsFile.readLines().mapNotNull { raw ->
        val line = raw.trimEnd()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("pool")) return@mapNotNull null
        val c = line.split('\t')
        if (c.firstOrNull() != "D") return@mapNotNull null
        require(c.size >= 6) { "池 D 数据行缺列（verdict 在第 6 列）：${c.joinToString("⇥")}" }
        Ruling(c[1], c[2], c[5])
    }

    private val keep by lazy { poolD().filter { it.verdict == "keep" }.map { it.title } }
    private val reject by lazy { poolD().filter { it.verdict != "keep" }.map { it.title } }

    @Test
    fun `池D 规模与分层就是用户裁的那 36 条`() {
        val d = poolD()
        assertEquals("池 D 总行数", 36, d.size)
        assertEquals("留（keep，不进教材，只作本门断言集）", 20, keep.size)
        assertEquals("不留（进负样本，层①8 + 层②8）", 16, reject.size)
        assertEquals(
            "不留的出处 id 必须是 D21..D36",
            (21..36).map { "D$it" },
            d.filter { it.verdict != "keep" }.map { it.id }.sorted()
        )
    }

    /**
     * 权重全正 ⇒ 没命中任何特征片时 `score` 恰为下界 0.5。这 16 条是教材里的负样本，
     * 模型若还停在 0.5，说明这一版随包模型根本没吃进这批裁决。
     */
    @Test
    fun `16 条不留每条都被随包模型推到下界之上`() {
        val m = shipped()
        val flat = reject.filter { m.score(it) == 0.5 }
        assertEquals("以下不留条目模型一点没学（分数仍在下界 0.5）：$flat", emptyList<String>(), flat)
    }

    /** 出厂阈值 1.01 不可达 ⇒ 本批无人被拦停。这句证明的是"阶段二关闭"，不是"模型分得开" */
    @Test
    fun `出厂阈值下本批 36 条一条都不拦停`() {
        val m = shipped()
        assertEquals("拦停数", 0, poolD().count { m.blocked(it.title) })
        assertEquals("开关必须是关的", false, m.blockingEnabled)
    }

    /** 上一条的空转守卫：阈值压到可达（0.0），本批 36 条必须全红——否则 `blocked()` 根本没在按阈值判 */
    @Test
    fun `负向对照：阈值压到可达时本批必须全部变红`() {
        val live = shipped().copy(blockThreshold = 0.0)
        assertTrue("0.0 会被 blockingEnabled 判成开启", live.blockingEnabled)
        val d = poolD()
        assertEquals("这条对不上就说明 blocked() 没在按阈值判", d.size, d.count { live.blocked(it.title) })
    }

    /**
     * 同一轮重训里的一对正反对照，钉「撤销负样本」有没有真落到分数上。
     * 《海棠依旧》：清退段那一行撤了，且没有别的负样本与它共用片段 ⇒ 必须恰好回到下界 0.5、零命中。
     * 《恰同学少年》：标注段那条 notred 改成 keep 了，可《同学两亿岁》还是层①负样本 ⇒
     * 共用的「同学」照旧打分，分数仍远在 0.5 之上，而且命中的就是那一片段。
     * 合起来的口径：**翻案是逐片段生效的，不是逐题名生效的**——只撤一条裁决不等于把这个名字洗干净。
     */
    @Test
    fun `两条翻案的落点：一条到底 一条被连坐`() {
        val m = shipped()
        assertEquals("海棠依旧撤干净后必须落回下界", 0.5, m.score("海棠依旧"), 1e-12)
        assertNull("海棠依旧不该再命中任何片段", m.topReason("海棠依旧"))
        assertEquals("恰同学少年仍被《同学两亿岁》顶着的分数", 0.9935358588660986, m.score("恰同学少年"), 1e-12)
        assertEquals("连坐它的就是这一片段", "同学", m.topReason("恰同学少年"))
    }

    /**
     * 不留最小分（`红旗谱` 0.99947…）**低于**留最大分（`川军团血战到底` 0.99999…），
     * 两栏重叠 ⇒ **不存在**任何一档阈值能把 16 条不留全拦住而 20 条留全放过。
     * 下面两条把重叠的代价也钉成实数：取"能把不留全拦"的那一档（=MIN_REJECT），
     * 本批判留的条目里有 3 条一起变红；退一档取 0.99 则是 5 条一起变红。
     * 这正是"这一档不许开"的本批实据——`rulings.md` §1 裁的是全局阈值曲线，这里裁的是这批裁决自己。
     */
    @Test
    fun `不留与留的分数端点钉在实测位且两栏重叠`() {
        val m = shipped()
        val minReject = reject.map { m.score(it) }.min()
        val maxKeep = keep.map { m.score(it) }.max()
        assertEquals("16 条不留的最小分", MIN_REJECT, minReject, 1e-12)
        assertEquals("20 条留的最大分", MAX_KEEP, maxKeep, 1e-12)
        assertTrue("端点不再交叉＝这批裁决被分开了，得重新读数：$minReject vs $maxKeep", minReject < maxKeep)
        assertEquals(
            "取『不留全拦』这一档时被连带拦停的判留条目",
            listOf("傻儿传奇之抗战到底", "女子特战队", "川军团血战到底"),
            keep.filter { m.score(it) >= MIN_REJECT }.sorted()
        )
        assertEquals("退一档取 0.99 时被连带拦停的判留条目", 5, keep.count { m.score(it) >= 0.99 })
    }

    companion object {
        /**
         * 2026-10-22 重训（池 D 并入）实跑读数；改教材或改归一化口径都要重新取数，不许顺手放宽。
         * 两个值都出自随包模型对裁决源题名的直接打分，与训练器语料无关。
         */
        private const val MIN_REJECT = 0.9994754787723784
        private const val MAX_KEEP = 0.999996585581694
    }
}
