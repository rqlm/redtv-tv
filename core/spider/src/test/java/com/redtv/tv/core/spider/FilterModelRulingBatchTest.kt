package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.VideoNormalizer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
 * - 台账判「不留」的，必须**按层各自落位**：层①逐条核落点（派生表 `sources` 带着出处），
 *   层② 2026-10-28 起整层退出教材，只核「确实未进教材」，且缺席必须有账——
 *   退出条数从两份裁决源现算，与派生表头、模型 meta 三处互校；
 * - 台账判「留」的，不得在教材负样本层以**同名同年**出现——与 `applyKeepVeto` 同一把尺；
 * - 随包模型对教材负样本层必须有**判别力**，按**同分母的命中率**比（负样本层被判离下界的占比高于
 *   正样本层），再看整层分数的**中位数**分离；并带一条负向对照证明这不是量语料；
 * - 出厂阈值下台账一条都不拦停；阈值压到可达时台账**全部**变红（空转守卫）；
 * - 翻案是**逐片段**生效的：模型里的负证据不许悬空（每条负证据都得有活着的负样本背书，
 *   `t:` 与 `d:` 两个命名空间各自核），而台账判「留」却与活着的负样本共享片段的
 *   **两个通道都仍被连坐**（题名侧与简介侧各一条实据）。
 *
 * 四件东西（台账 `labels.tsv`、教材派生表、随包模型、预置片库）全部现读，
 * 解析与简介 join 收在 [Mod1Artifacts]，不在 Kotlin 里抄第二份。
 */
class FilterModelRulingBatchTest {

    private val assets by lazy {
        listOf("src/main/assets", "../../app/src/main/assets", "app/src/main/assets")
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

    /**
     * 教材负样本层的题名片段全集（带 `t:` 前缀）：模型里带负出处的题名片段，只能来自这里。
     * 键**必须带命名空间**——`provenance` 的键就是模型里的键（`t:` / `d:`），
     * 拿去掉前缀的片段去查它，查到的永远是 `null`，负证据那几条门会一起退化成恒真。
     */
    private val negativeTitleFragments: Set<String> by lazy {
        negatives.flatMap { FilterFeatures.titleFeatures(it.title) }.toSet()
    }

    /**
     * 教材负样本层的简介片段全集（带 `d:` 前缀）：只数**有简介的行**，与 `Learner.growWithStats`
     * 的 d 通道同一口径（`featuresOf` 的 SYNOPSIS 分支 `require(简介非空)`）。
     * 简介从片库现取（派生表不带简介），取法与出货时同一把尺，见 [Mod1Artifacts.textbookInputs]。
     */
    private val negativeDescFragments: Set<String> by lazy {
        Mod1Artifacts.textbookInputs().second.filter { it.synopsis.isNotBlank() }
            .flatMap { FilterFeatures.synopsisFeatures(it.title, it.synopsis).features }.toSet()
    }

    /** 两个通道的负证据片段合起来，才是「模型里带负出处的片该落在的域」 */
    private val negativeFragments: Set<String> by lazy { negativeTitleFragments + negativeDescFragments }

    /**
     * 随包模型的逐片出处：**完整模型键** → (负命中, 正命中)。
     *
     * 训练器写权重行时把出处一并写在行尾（`片段⇥权重⇥# neg=N pos=M`），而 `片段` 这一格
     * 从 v2 起**带着命名空间**（`t:` / `d:`），所以这张表的键也带前缀。
     * 查它只许用完整键：v1 时代两边都无前缀所以怎么查都对，接线后一半的键变成了 `d:`，
     * 用 `substringAfter(':')` 去查会得到满屏的 `null`，于是「抽掉负证据必须变红」与
     * 「负证据不许悬空」两条门一起**空转**——一片没抽掉，对照恒绿。
     * 同一把 bug 的两种命运都有实据（2026-10-29 变异取证）：在旧的**比条数**判据下它恒绿、抓不住；
     * 换成现在的命中率判据后它**必红**，撞在「抽掉负证据后判据依然成立……这两条量的是语料不是模型」那句上。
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

    /** 某个模型键在教材里被几条负样本命中（完整键入，缺记录当 0） */
    private fun negEvidence(key: String): Int = provenance[key]?.first ?: 0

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
     * 台账判「不留」的，必须**按层各自落位**。两层是两种裁定，所以问的是两句话：
     *
     * - **层①（notred = 内容非红）**：逐条核落点，精确到裁决条目（派生表 `sources` 带着
     *   `label#<id>:notred` 出处）。豁免只有一种：这条裁决的题名与正样本撞了名，被**成对剔除**
     *   （正负两边都不进教材，派生表尾部记着冲突清单）。
     * - **层②（red-reject = 红而用户不收）**：2026-10-28 的裁定是**整层退出教材**（模型可以学
     *   「桶之外」的东西，但教材里一条都不留），所以这里只许核「确实未进教材」——
     *   它的出处若出现在任何一层，就是裁定被推翻了。
     *
     * 「缺席」本身不是证据：改裁决没重训、或者训练器整个不吃 red-reject，看起来一模一样。
     * 所以缺席必须**有账可查**：派生表头那行「层② 退出教材：N 条」由训练器现场写出，
     * 这里从两份裁决源（历史清退快照 + 台账）按同一把尺现算一遍 N，再与模型 meta 的
     * `neg2_excluded` 三处互校。层② 一旦不再整层退出、或某批 red-reject 裁决被悄悄吞掉，
     * 这三个数立刻对不上。
     */
    @Test
    fun `台账判不留按层各自落位：层①逐条核，层②只核确已退出且退出条数三处对得上`() {
        val conflicts = Mod1Artifacts.corpusConflicts().map { VideoNormalizer.normTitle(it) }.toSet()

        // ── 层①：逐条核落点
        val notred = ledger.filter { it.verdict == "notred" }
        assertTrue("台账里没有一条『内容非红』裁决", notred.isNotEmpty())
        val missing = notred.filter { r ->
            val landed = corpus.any { it.layer == "neg1" && it.sources.contains("label#${r.id}:${r.verdict}") }
            !landed && VideoNormalizer.normTitle(r.title) !in conflicts
        }
        val shown = missing.map { "${it.id} ${it.title}" }
        assertEquals(
            "以下『不留』裁决没有落进教材层①（台账改了却没重训）：$shown",
            emptyList<String>(), shown
        )

        // ── 层②：只核确实未进教材，且不许漏进层①
        val redReject = ledger.filter { it.verdict == "red-reject" }
        assertTrue("台账里没有一条『红而用户不收』裁决，层②这一半的门空转", redReject.isNotEmpty())
        val leaked = redReject.filter { r ->
            corpus.any { it.sources.contains("label#${r.id}:${r.verdict}") }
        }.map { "${it.id} ${it.title}" }
        assertEquals(
            "层② 裁决的出处出现在教材里（「层② 整层退出」这条裁定被推翻，或它被当成层①训进去了）：$leaked",
            emptyList<String>(), leaked
        )

        // ── 缺席的账：现算层②退出条数 ↔ 派生表头 ↔ 模型 meta，三处相等
        val recomputed = layer2ExitCount()
        val header = Regex("# 层② 退出教材：(\\d+) 条").find(Mod1Artifacts.corpusText())
            ?: error("派生表头读不出「层② 退出教材：N 条」那一行")
        val declared = header.groupValues[1].toInt()
        assertEquals("派生表头声明的层②退出条数与两份裁决源现算的不等", declared, recomputed)
        assertEquals(
            "模型 meta 的 neg2_excluded 与现算的层②退出条数不等（改了裁决没重训）",
            recomputed, shipped().meta["neg2_excluded"]?.toIntOrNull()
        )
        assertTrue(
            "现算层②退出 0 条＝台账里红而用户不收的裁决全都没被算进教材之外，这条门空转",
            recomputed > 0
        )
    }

    /**
     * 从两份裁决源现算「层② 退出教材」的折叠条数，口径与 `TrainingCorpus` 逐字对齐：
     * 清退快照按「归一题名命中军旅/年代词表」定层，台账的 `red-reject` 直接是层②；
     * keep 只撤销快照那侧的同名**且**同年行（[vetoKey] 那把尺），最后按归一题名折叠。
     *
     * 层②的判据只认军旅/年代两张词表，其余一律层①——与 `TrainingCorpus.layerOf` 同一把尺；
     * 这里把它现算一遍，是为了让「层②整层退出」这句裁定留下可对账的数，而不是表头上一行字。
     */
    private fun layer2ExitCount(): Int {
        val military = VideoNormalizer.CATEGORY_PATTERNS.getValue("军旅")
        val period = VideoNormalizer.CATEGORY_PATTERNS.getValue("年代")
        fun isLayer2(title: String): Boolean {
            val n = VideoNormalizer.normTitle(title)
            return military.containsMatchIn(n) || period.containsMatchIn(n)
        }
        val keepKeys = ledger.filter { it.verdict == "keep" }.map { vetoKey(it.title, it.year) }.toSet()
        val fromPurges = Mod1Artifacts.purgeSnapshot()
            .filter { isLayer2(it.title) && vetoKey(it.title, it.year) !in keepKeys }
            .map { VideoNormalizer.normTitle(it.title) }
        val fromLedger = ledger.filter { it.verdict == "red-reject" }.map { VideoNormalizer.normTitle(it.title) }
        return (fromPurges + fromLedger).distinct().size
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
     * 权重档位整体下移，1500 名的截断线切进这一档，40 条负样本的独占片段整片落榜，
     * 模型对它们只能给下界 0.5——那是**模型容量**的事实，不是闭环坏了。
     *
     * **判据口径在接线前重设过一次**（2026-10-29，Task 8）。原来第一条问的是
     * 「被判离下界的负样本**条数** > 正样本条数」：两组分母根本不等（负 194 / 正 857），
     * 拿条数比大小不是在同一口径上比——正样本只要有一点儿命中就追平甚至反超，
     * 而模型什么都不学也可能「赢」。所以改成同分母的**命中率**：各组 `>0.5` 的占比，
     * 负样本层的占比必须高过正样本层的占比。
     *
     * 接线后的实测把接线前的两条预言都纠了一遍，当场登记在这里，免得下一轮再照旧论述推断：
     *
     * - 简报原先写「接线后旧判据**结构性不可能成立**」——**不实**：把那句改回旧的比条数判据原样跑过，
     *   它照旧绿。重设的真正理由只是上面那句「口径不齐」，不是「必然红」。
     * - 旧论述还写「接线后简介通道让大批正样本拿到证据，于是判据成败由分母决定」——**方向反了**。
     *   路由是**二选一不叠加**：正样本改走 d 通道就拿不到题名侧的证据；而 d 词表里带负出处的片段
     *   只来自 89 条负样本的简介，857 条正样本有 854 条落在恰好 0.5（一片没命中）。
     *   2026-10-29 实测：正样本被判离下界从题名打分的 228 掉到走路由的 3，负样本两种口径都是 193。
     * - 因此本条换来的**不是更严，是分母免疫、量纲对齐**（负层一旦长过正层，旧判据会因分母反超白给绿）。
     *   代价也得写明白：「正样本侧的简介 join 断了」这一种退化，旧判据抓得住、命中率判据**静默放行**；
     *   那一腿不在本条，由 `FilterModelShippedTest` 的路由实读门 + 逐片出处门、
     *   `ReviewSynopsisWiringTest` 的三处简介宽度同源门接管。
     *
     * 三条判据（一条读数都不抄）：
     *
     * 1. **方向**：负样本层被判离下界的**命中率**必须高于正样本层的——空表（两边都 0%）与
     *    乱表（两边都 100%）都过不了这一条，分母不等也照样可比。
     * 2. **分离**：负样本的分数**中位数**必须高于正样本的——不是"有几条过了线"，
     *    而是整层负样本都被系统性往「非红」那一侧推。（这条口径没动，接线后重取读数即绿。）
     * 3. **负向对照**：把模型里**带负出处**的片段全抽掉，第 1 条必须不成立——
     *    否则这两条量的是语料不是模型。查证一律走**完整模型键**（`provenance` 的键带命名空间），
     *    拿去掉前缀的片段去查会得到满屏 `null`，"抽掉了负证据"其实一片没抽，
     *    这条对照当场退化成恒真（v2 接线前就是这个形状，见本类 KDoc）。
     *
     * 输入的简介与出货时同一把尺（[Mod1Artifacts.textbookInputs]）：v2 以简介为主，
     * 只喂题名就是在给一个双通道模型喂单通道输入，读出来的判别力不是它真正的那份。
     *
     * 曾经还有第 4 条"凡模型收录了某条负样本的任一片段，该负样本就必须被判离下界"，
     * 2026-10-28 推掉：权重全为正 ⇒ 命中任一片段就有 z>0 ⇒ 分数必然 > 0.5，
     * 那条判据**结构上不可能变红**，属于假装有牙的门，删掉。
     *
     * "模型与教材同源"那一腿不在这里：`FilterModelShippedTest` 的**逐片出处互校**门
     * （模型每片的 `# neg=N pos=M` ↔ 教材派生表 + 片库简介现算的 df，两个通道逐片相等）管的就是那一腿。
     */
    @Test
    fun `随包模型对教材负样本层有判别力（负向对照：抽掉负证据必须变红）`() {
        val m = shipped()
        val (positives, negatives) = Mod1Artifacts.textbookInputs()
        assertTrue("教材一条负样本都没有，判别力无从可测", negatives.isNotEmpty())
        assertTrue("教材一条正样本都没有，判别力无从可测", positives.isNotEmpty())
        val posScores = positives.map { m.score(it) }
        val negScores = negatives.map { m.score(it) }

        val posAbove = posScores.count { it > 0.5 }
        val negAbove = negScores.count { it > 0.5 }
        val posRate = posAbove.toDouble() / posScores.size
        val negRate = negAbove.toDouble() / negScores.size
        assertTrue(
            "模型对负样本层没有判别力（命中率：负 $negAbove/${negScores.size}=$negRate，" +
                "正 $posAbove/${posScores.size}=$posRate）",
            negRate > posRate
        )

        val negMedian = median(negScores)
        val posMedian = median(posScores)
        assertTrue(
            "负样本的分数中位数没有高于正样本（负 $negMedian / 正 $posMedian）——整层负样本没被系统性往「非红」推",
            negMedian > posMedian
        )

        // 负向对照：按完整模型键查出处，把带负证据的片段全抽掉，方向那条必须不成立
        val stripped = m.copy(weights = m.weights.filterKeys { negEvidence(it) == 0 })
        val strippedNeg = negatives.count { stripped.score(it) > 0.5 }.toDouble() / negScores.size
        val strippedPos = positives.count { stripped.score(it) > 0.5 }.toDouble() / posScores.size
        assertTrue(
            "抽掉负证据后判据依然成立（命中率 负 $strippedNeg / 正 $strippedPos）——这两条量的是语料不是模型",
            !(strippedNeg > strippedPos)
        )
        assertTrue(
            "抽负证据前后词表没变（${m.weights.size} 片）——一条带负出处的片段都没被认出来，上一条对照是空转",
            stripped.weights.size < m.weights.size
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
     * 接线到双通道之后，"共享片段"这件事有了**两个通道各自的一份**，所以结论也得两个通道各读一遍：
     *
     * 1. **模型的负证据不许悬空**：模型里任何带负出处的片段（**按完整命名空间键查**），
     *    都必须同时属于某条**仍在教材负样本层**的片子——题名片段落在 `t:` 那一份里，
     *    简介片段落在 `d:` 那一份里（只数有简介的负样本行，与训练侧同一口径）。
     *    撤掉的裁决、以及改了裁决没重训，都在这里露头；被撤的快照不许再当证据。
     * 2. **这条门得真在测**：台账里至少有一条判「留」、且同名同年地撤销过历史清退快照；
     *    没有它，第 3、4 条就没有案主，整条门会空转。
     * 3. **题名侧的连坐实据**：判「留」却与活着的负样本共享带负出处**题名片段**的那些，
     *    题名通道的分数仍被顶离下界。撤裁决撤不掉的是名字，不是年份。
     * 4. **简介侧的连坐实据**（2026-10-29 接线后新增的读数）：判「留」而片库里那段简介与活着的
     *    负样本共享带负出处**简介片段**的那些，走简介通道后**照样**被顶离下界——
     *    也就是说"改走简介"并不自动洗白：简介里只要留着同一批非红说法，证据就还在。
     *    这条不是把第 3 条换个说法：两个通道的证据集互不相交（前缀不同、来源不同），
     *    所以任何一边空转都会被另一边问住。案主同样不写死：逐条现算。
     *
     * 为什么两条"顶住"分开量而不是合起来量：一个条目走哪一路由由推理侧决定，
     * 拿题名喂就是第 3 条的口径，喂上库里的简介就是第 4 条的口径——两条各自闭合，
     * 才不会出现"分数来自简介、结论写在题名"的那种错位。
     */
    @Test
    fun `翻案是逐片段生效的：负证据不许悬空，共享片段的仍被连坐`() {
        val m = shipped()

        val orphan = m.weights.keys
            .filter { negEvidence(it) > 0 && it !in negativeFragments }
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
            FilterFeatures.titleFeatures(k.title).any { f -> f in m.weights && negEvidence(f) > 0 && f in negativeTitleFragments }
        }
        assertTrue(
            "台账判『留』的条目里没有一条与活着的负样本共享带负出处的题名片段——『题名侧连坐』这条结论已空转，得重新读数",
            collateral.isNotEmpty()
        )
        val topped = collateral.filter { m.score(FilterInput(it.title)) > 0.5 }
        assertEquals(
            "共享题名片段的判留条目没有被顶离下界（连坐结论不成立）：${collateral.map { it.title }}",
            collateral.size, topped.size
        )

        val descCollateral = ledger.filter { it.verdict == "keep" }.filter { k ->
            val synopsis = librarySynopsisOf(k.title, k.year)
            if (synopsis.isBlank()) false
            else FilterFeatures.synopsisFeatures(k.title, synopsis).features
                .any { f -> f in m.weights && negEvidence(f) > 0 && f in negativeDescFragments }
        }
        assertTrue(
            "判『留』的条目里没有一条在简介侧与活着的负样本共享带负出处的片段——『简介侧连坐』这条结论已空转，得重新读数",
            descCollateral.isNotEmpty()
        )
        val descTopped = descCollateral.filter {
            val input = FilterInput(it.title, librarySynopsisOf(it.title, it.year))
            m.channelOf(input) == FilterChannel.SYNOPSIS && m.score(input) > 0.5
        }
        assertEquals(
            "共享简介片段的判留条目没有走简介通道并被顶离下界（简介侧连坐结论不成立）：${descCollateral.map { it.title }}",
            descCollateral.size, descTopped.size
        )
    }

    /**
     * 片库里这部片子的简介（同名 + 撞年取最长，与教材负样本同一把尺）。
     * 台账本身不带简介列，所以简介侧的案主只能这样 join 出来——取法与 [Mod1Artifacts.textbookInputs]
     * 同一份，不在这里另写一把尺。
     */
    private fun librarySynopsisOf(title: String, year: String): String = Mod1Artifacts.synopsisFor(
        Mod1Artifacts.libraryIndex(), VideoNormalizer.normTitle(title), Mod1Artifacts.normYear(year)
    )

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
