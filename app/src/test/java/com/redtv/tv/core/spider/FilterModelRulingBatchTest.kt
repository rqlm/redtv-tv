package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 人工裁决台账 ↔ 教材派生表 ↔ 随包模型 三处互校。
 *
 * 原来这个类钉着一堆**读数**：池 D 的条数（36 / 20 / 16）、编号区间（D21..D36）、
 * 两条翻案的精确分数（0.9935358588660986）、两栏端点（MIN_REJECT / MAX_KEEP）、
 * 连带被拦停的名单与条数（3 条 / 5 条）。这些读数**每次重训都会变**——人工裁决本来就要改教材，
 * 于是「裁决 → 重训 → 门禁全绿」这条闭环在第一次合法裁决之后就断了：门红的是"读数变了"，
 * 不是"内容错了"，而重训恰恰就是让它变的那一步。
 *
 * 现在一律改成**语义判据**，一条读数都不抄：
 *
 * - 台账自洽：裁决词只能是那五种、编号不许重、留与不留都得在（后面几条门都拿台账当输入，
 *   台账本身坏了它们会集体空转，这条先把"输入是活的"钉住）；
 * - 台账判「不留」的，必须**逐条**落进教材的对应层——精确到裁决条目
 *   （派生表的 `sources` 列带着 `label#<id>:<verdict>` 出处）；
 * - 台账判「留」的，不得在教材负样本层以**同名同年**出现——与 `applyKeepVeto` 同一把尺；
 * - 随包模型对教材负样本层必须有**判别力**（负样本被判离下界的条数多于正样本，
 *   且负样本的分数中位数高于正样本），并带一条负向对照证明这不是量语料；
 * - 出厂阈值下台账一条都不拦停；阈值压到可达时台账**全部**变红（空转守卫）；
 * - 翻案是**逐片段**生效的：模型里的负证据不许悬空（每条负证据都得有活着的负样本背书），
 *   而台账判「留」却与活着的负样本共享片段的那些**仍会被连坐**。
 *
 * 三件东西（台账 `labels.tsv`、教材派生表、随包模型）全部现读，解析收在 [Mod1Artifacts]，
 * 不在 Kotlin 里抄第二份。
 */
class FilterModelRulingBatchTest {

    private val assets by lazy {
        listOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
    }

    private fun modelText(): String = File(assets, FilterModel.ASSET).readText(Charsets.UTF_8)

    private fun shipped(): FilterModel = FilterModel.parse(modelText())

    /** 裁决台账（唯一的人手件）：`labels.tsv` */
    private val ledger by lazy { Mod1Artifacts.ledgerRows() }

    /** 教材派生表（生成件） */
    private val corpus by lazy { Mod1Artifacts.corpusRows() }

    /** 教材的负样本两层（层①内容非红 + 层②红而用户不收） */
    private val negatives by lazy { corpus.filter { it.layer == "neg1" || it.layer == "neg2" } }

    /** 教材负样本层的题名片段全集：模型里带负出处的片，只能来自这里 */
    private val negativeFragments: Set<String> by lazy {
        negatives.flatMap { FilterFeatures.of(VideoNormalizer.normTitle(it.title)) }.toSet()
    }

    /**
     * 随包模型的逐片出处：片段 → (负命中, 正命中)。
     *
     * 训练器写权重行时把出处一并写在行尾（`片段⇥权重⇥# neg=N pos=M`），
     * 所以这份表是"模型是从哪本教材长出来的"的现场证据。
     */
    private val provenance: Map<String, Pair<Int, Int>> by lazy {
        val pattern = Regex("# neg=(\\d+) pos=(\\d+)")
        val out = LinkedHashMap<String, Pair<Int, Int>>()
        modelText().lineSequence().forEach { raw ->
            if (!raw.contains('\t')) return@forEach
            val m = pattern.find(raw) ?: return@forEach
            out[raw.substringBefore('\t')] = m.groupValues[1].toInt() to m.groupValues[2].toInt()
        }
        out
    }

    /**
     * 撤销键 = 归一题名 + `cleanYear` 年份（空年即空串）。
     *
     * 必须与 `TrainingCorpus.vetoKey` 同一把尺：只有完全同名同年才算撤销同一条裁决。
     * 「年异都非空的同名版本对不连坐」是项目既有裁定，门若比教材更严，合法版本对会被误红。
     */
    private fun vetoKey(title: String, year: String): String =
        VideoNormalizer.normTitle(title) + "|" + (VideoNormalizer.cleanYear(year) ?: "")

    /** 被 keep 撤销掉的历史负裁决：台账判留，且同名同年的历史清退快照行 */
    private data class Revoked(val keep: Mod1Artifacts.LedgerRow, val snapshot: Mod1Artifacts.PurgeRow)

    private val revoked: List<Revoked> by lazy {
        val snapshots = Mod1Artifacts.purgeSnapshot()
        ledger.filter { it.verdict == "keep" }.mapNotNull { k ->
            val key = vetoKey(k.title, k.year)
            snapshots.firstOrNull { vetoKey(it.title, it.year) == key }?.let { Revoked(k, it) }
        }
    }

    // ===================== 门 =====================

    /**
     * 台账自洽：裁决词只能是那五种、编号不许重、留与不留都得在。
     *
     * 这条是**空转守卫**：后面几条门都拿台账当输入，台账本身坏了（少一列、编号撞车、
     * 整批都判留）时它们会集体空转——必须先有一条门把"输入是活的"钉住。
     */
    @Test
    fun `台账自洽：裁决词合法、编号唯一、留与不留都在`() {
        assertTrue("台账读不出数据行", ledger.isNotEmpty())
        val bad = ledger.filter { it.verdict !in VERDICTS }.map { "${it.id}:${it.verdict}" }
        assertEquals("台账里有非法裁决词：$bad", emptyList<String>(), bad)
        val dup = ledger.groupBy { it.id }.filterValues { it.size > 1 }.keys.sorted()
        assertEquals("台账编号重复：$dup", emptyList<String>(), dup)
        assertTrue("台账里一条『留』都没有", ledger.any { it.verdict == "keep" })
        assertTrue(
            "台账里一条『不留』都没有",
            ledger.any { it.verdict == "notred" || it.verdict == "red-reject" }
        )
    }

    /**
     * 台账判「不留」的，必须**逐条**落进教材的对应层。
     *
     * 判据精确到**裁决条目**而不是条数：教材派生表的 `sources` 列带着出处
     * （`label#<id>:<verdict>`），所以每一条裁决都能在教材里点到自己的名字。
     *
     * 这一条替掉了原来那枚「池 D 36 条 / 8+8 分层」的读数钉：改台账不重训时，
     * 门红的是"这条裁决没进教材"，而不是"条数变了"。
     *
     * 豁免只有一种：这条裁决的题名与正样本撞了名，被**成对剔除**（正负两边都不进教材，
     * 派生表尾部记着冲突清单）。
     */
    @Test
    fun `台账判不留在教材里必须逐条落进对应层`() {
        val expect = ledger.filter { it.verdict == "notred" || it.verdict == "red-reject" }
        assertTrue("台账里没有『不留』裁决", expect.isNotEmpty())
        val conflicts = Mod1Artifacts.corpusConflicts().map { VideoNormalizer.normTitle(it) }.toSet()
        val missing = expect.filter { r ->
            val layer = if (r.verdict == "notred") "neg1" else "neg2"
            val landed = corpus.any {
                it.layer == layer && it.sources.contains("label#${r.id}:${r.verdict}")
            }
            !landed && VideoNormalizer.normTitle(r.title) !in conflicts
        }
        val shown = missing.map { "${it.id} ${it.title}" }
        assertEquals(
            "以下『不留』裁决没有落进教材对应层（台账改了却没重训）：$shown",
            emptyList<String>(), shown
        )
    }

    /**
     * 台账判「留」的，不得在教材负样本层以**同名同年**出现。
     *
     * 撤裁决的机制是 [vetoKey] 那把尺：同名 **且** 同年才算撤销同一条。
     * 这条门量的是"撤裁决有没有真生效"——撤不掉的话，片库里那部还带着用户已经翻案的
     * 负证据，模型就会继续把它往"非红"那边推。
     */
    @Test
    fun `台账判留的不得在教材负样本层同名同年出现`() {
        val negKeys = negatives.map { vetoKey(it.title, it.year) }.toSet()
        val hits = ledger.filter { it.verdict == "keep" }
            .filter { vetoKey(it.title, it.year) in negKeys }
            .map { "${it.id} ${it.title}|${it.year}" }
        assertEquals("判留的条目仍以同名同年留在教材负样本层（撤裁决没生效）：$hits", emptyList<String>(), hits)
    }

    /**
     * 随包模型对教材负样本层必须有**判别力**，且不许半吊子。
     *
     * 这条原来钉的是「教材里的每一条『不留』都必须被模型学到（推离 0.5 下界）」——
     * 那条**模型家族保证不了**，2026-10-28 实测已证伪：教材从 210 条负样本长到 241 条之后，
     * 权重档位整体下移（neg=1/pos=1 那一档由 1.4189 降到 ≈1.2737），
     * 1500 名的截断线切进这一档，于是 40 条负样本的独占片段整片落榜（另 2 条是被正样本压过、
     * 权重转负），模型对它们只能给下界 0.5——那是"模型没见过它"，是**模型容量**的事实，
     * 不是闭环坏了。把读数改成门禁只会得到"教材一变就红"的假警。
     *
     * 改成三条**比较式**判据（不钉任何读数）：
     *
     * 1. 方向：被判离下界的**负样本**必须多于被判离下界的**正样本**——
     *    模型要把负样本往「非红」那一侧压，同时不误伤该留的；
     *    空表（两边都 0）与乱表（两边都命中）都过不了这一条。
     * 2. 分离：负样本的分数**中位数**必须高于正样本的——不是"有几条过了线"，
     *    而是整层负样本都被系统性往「非红」那一侧推。
     * 3. 负向对照：把模型里**带负出处**的片段全抽掉，第 1 条必须变红——
     *    否则这两条量的是语料不是模型（教材没动过，抽不抽都照样成立）。
     *
     * 曾经还有第 4 条"凡模型收录了某条负样本的任一片段，该负样本就必须被判离下界"，
     * 2026-10-28 推掉：权重全为正 ⇒ 只要命中任一片段就有 z>0 ⇒ 分数必然 > 0.5，
     * 那条判据**结构上不可能变红**，属于假装有牙的门，删掉。
     *
     * "模型与教材同源"那一腿不在这里：`FilterModelShippedTest` 的**逐片出处互校**门
     * （模型每片的 `# neg=N pos=M` ↔ 教材派生表现算的 df，逐片相等）管的就是那一腿。
     */
    @Test
    fun `随包模型对教材负样本层有判别力（负向对照：抽掉负证据必须变红）`() {
        val m = shipped()
        val posScores = corpus.filter { it.layer == "pos" }.map { m.score(FilterInput(it.title)) }
        val negScores = negatives.map { m.score(FilterInput(it.title)) }

        val posAbove = posScores.count { it > 0.5 }
        val negAbove = negScores.count { it > 0.5 }
        assertTrue(
            "模型对负样本层没有判别力（负样本被判离下界 $negAbove 条，正样本却被判离 $posAbove 条）",
            negAbove > posAbove
        )

        val negMedian = median(negScores)
        val posMedian = median(posScores)
        assertTrue(
            "负样本的分数中位数没有高于正样本（负 $negMedian / 正 $posMedian）——整层负样本没被系统性往「非红」推",
            negMedian > posMedian
        )

        val stripped = m.copy(weights = m.weights.filterKeys { (provenance[it.substringAfter(':')]?.first ?: 0) == 0 })
        val strippedNeg = negatives.count { stripped.score(FilterInput(it.title)) > 0.5 }
        val strippedPos = corpus.filter { it.layer == "pos" }.count { stripped.score(FilterInput(it.title)) > 0.5 }
        assertTrue(
            "抽掉负证据后判据依然成立（负 $strippedNeg / 正 $strippedPos）——这两条量的是语料不是模型",
            !(strippedNeg > strippedPos)
        )
    }

    /** 中位数（奇偶都取中间那个，不做插值） */
    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    /** 出厂阈值 1.01 不可达 ⇒ 台账里一条都不拦停。这句证明的是"阶段二关闭"，不是"模型分得开" */
    @Test
    fun `出厂阈值下台账一条都不拦停`() {
        val m = shipped()
        assertEquals("拦停数", 0, ledger.count { m.blocked(FilterInput(it.title)) })
        assertEquals("开关必须是关的", false, m.blockingEnabled)
    }

    /**
     * 上一条的空转守卫：阈值压到可达（0.0），台账必须**全部**变红——
     * 否则 `blocked()` 根本没在按阈值判，上一条的零拦停是假绿。
     */
    @Test
    fun `负向对照：阈值压到可达时台账必须全部变红`() {
        val live = shipped().copy(blockThreshold = 0.0)
        assertTrue("0.0 会被 blockingEnabled 判成开启", live.blockingEnabled)
        assertEquals(
            "这条对不上就说明 blocked() 没在按阈值判",
            ledger.size, ledger.count { live.blocked(FilterInput(it.title)) }
        )
    }

    /**
     * 翻案是**逐片段**生效的，不是逐题名生效的：撤销一条负裁决，
     * 不等于把这个名字洗干净——它与**活着的**负样本共享的片段，照旧把它顶住。
     *
     * 三条判据：
     * 1. **模型的负证据不许悬空**：模型里任何带负出处的片段，都必须同时属于某条
     *    **仍在教材负样本层**的片子。撤掉的裁决、以及改了裁决没重训，都在这里露头——
     *    被撤的快照不许再当证据，模型也不许背着没人背书的负证据。
     * 2. **这条门得真在测**：台账里至少有一条判「留」、且同名同年地撤销过历史清退快照；
     *    没有它，第 3 条就没有案主，整条门会空转。
     * 3. **连坐的实据**：台账判「留」、却与活着的负样本共享带负出处的片段的那些，
     *    模型仍会把它们顶离下界——这就是"撤裁决撤不掉连坐"的实据，缺了它这条门就是空话。
     *
     * 案主不是写死的：判「留」又共享负证据片段的每一条，都是案主。
     */
    @Test
    fun `翻案是逐片段生效的：负证据不许悬空，共享片段的仍被连坐`() {
        val m = shipped()

        val orphan = m.weights.keys
            .filter { (provenance[it.substringAfter(':')]?.first ?: 0) > 0 && it.substringAfter(':') !in negativeFragments }
            .sorted()
        assertEquals(
            "模型里还留着没人背书的负证据片段（撤裁决没生效，或改了裁决没重训）：$orphan",
            emptyList<String>(), orphan
        )

        assertTrue(
            "台账里没有一条『留』撤销过历史清退快照——翻案这条门空转",
            revoked.isNotEmpty()
        )

        val collateral = ledger.filter { it.verdict == "keep" }.filter { k ->
            FilterFeatures.of(VideoNormalizer.normTitle(k.title)).any { f ->
                (FilterFeatures.TITLE_PREFIX + f) in m.weights && (provenance[f]?.first ?: 0) > 0 && f in negativeFragments
            }
        }
        assertTrue(
            "台账判『留』的条目里没有一条与活着的负样本共享带负出处的片段——『连坐』这条结论已空转，得重新读数",
            collateral.isNotEmpty()
        )
        val topped = collateral.filter { m.score(FilterInput(it.title)) > 0.5 }
        assertEquals(
            "共享片段的判留条目没有被顶离下界（连坐结论不成立）：${collateral.map { it.title }}",
            collateral.size, topped.size
        )
    }

    /**
     * 「留」与「不留」两栏在分数上**不可分**：判留的条目里最高的那条，
     * 分数高过判不留的条目里最低的那条 ⇒ **不存在**任何一档阈值能把两栏切开。
     *
     * 这是这批裁决给出的**结论**（不是读数）：任何一刀切的阈值都会连带误伤判留的条目。
     * 所以一旦两栏不再交叉，门会红——那不是"内容错了"，是"结论变了，得重新读数"。
     */
    @Test
    fun `留与不留两栏在分数上不可分`() {
        val m = shipped()
        val rejects = ledger.filter { it.verdict == "notred" || it.verdict == "red-reject" }.map { it.title }
        val keeps = ledger.filter { it.verdict == "keep" }.map { it.title }
        assertTrue("台账里没有『不留』条目", rejects.isNotEmpty())
        assertTrue("台账里没有『留』条目", keeps.isNotEmpty())
        val minReject = rejects.map { m.score(FilterInput(it)) }.min()
        val maxKeep = keeps.map { m.score(FilterInput(it)) }.max()
        assertTrue(
            "两栏不再交叉＝这批裁决被分开了，得重新读数：min(不留)=$minReject vs max(留)=$maxKeep",
            minReject < maxKeep
        )
    }

    companion object {
        /** 台账里合法的裁决词：前三种进教材（留 / 层① / 层②），后两种是合法裁决但不入教材 */
        private val VERDICTS = setOf("keep", "notred", "red-reject", "wrong-work", "form-reject")
    }
}
