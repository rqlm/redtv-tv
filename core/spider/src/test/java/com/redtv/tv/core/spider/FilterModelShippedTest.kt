package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.VideoNormalizer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 随包模型的出包门。**判据一律语义化**：不再有第二份写死的读数。
 *
 * 为什么不再钉数：这门曾经钉着「预置片库活条目 879」和「分布指纹 529/52/322/174」。
 * 人工裁决本来就要改片库、改教材、改模型——钉的是某一天的读数，于是「裁决 → 重训 → 门禁全绿」
 * 这条闭环在第一次合法裁决之后��断了：门红的是"读数变了"，不是"内容错了"，而重训恰恰是让它变的那一步。
 * 2026-10-28 起只钉**跨件互校**与**自洽**：
 *
 * - 片库活条目 ↔ 教材正样本：**同一把尺现折一遍，逐条相等**（题名、年份；剔除清单的键是 (题名, 年份)）；
 * - 豆瓣双片单 / 简介总表：**一行都不许被解析器静默丢掉**；
 * - 随包模型 ↔ 教材派生表 ↔ 回测报告：同一组数（pos/neg1/neg2/特征数）、同一份模型 md5；
 * - 回测报告 §2 的整条阈值曲线 ↔ 随包模型在教材正样本上的实测：**逐档相等**（正负两列都逐档）；
 * - 回测报告 §3 的通道路由 ↔ app 侧现数：**逐行相等**，且「走题名」与「简介有效字数不足」是同一批。
 *
 * 这四条合起来替掉了原来那枚分布指纹，而且更硬：手改模型、报告过期、教材与片库脱节，
 * 三种坏法一种都放不过；而一次合法人工裁决走完重训，一路绿。
 *
 * 数字还在报告里，但**报告是生成的、模型是生成的、派生表也是生成的**——三份生成件互校，
 * 比任何手抄的第二份副本都可靠。
 */
class FilterModelShippedTest {

    private val assets by lazy {
        val dir = listOf("src/main/assets", "../../app/src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
        dir
    }

    private val modelFile = File(assets, FilterModel.ASSET)

    /** 每次现读，不缓存：T5 重训完立刻就能验，不留"跑过旧模型"的绿 */
    private fun shipped(): FilterModel = FilterModel.parse(modelFile.readText(Charsets.UTF_8))

    private fun doulistTitles(): List<String> = listOf(
        "douban_doulist_2800791.csv", "douban_doulist_108592425.csv"
    ).flatMap { name ->
        File(assets, name).readLines().drop(1).filter { it.isNotBlank() }
            .mapNotNull { line -> DoubanDoulist.parseRow(line).firstOrNull()?.takeIf { it.isNotBlank() } }
    }

    private fun synopsisTitles(): List<String> =
        File(assets, "douban_synopsis.tsv").readLines().filter { it.isNotBlank() }
            .map { line -> val t = line.indexOf('\t'); if (t <= 0) line.trim() else line.substring(0, t) }
            .filter { it.isNotBlank() }

    /**
     * 三份「都该留着」的语料拼成的名单，不去重（口径与 RedLineWordCollateralTest 一致：行数就是那些数）。
     *
     * 活条目的题名走 [Mod1Artifacts]——片库只有一份读法（复制到临时目录再开，`assets` 里直开会长出
     * `-wal/-shm` 打进 APK），这里不再自己开第二次。
     */
    private fun positiveTitles(): List<String> =
        Mod1Artifacts.liveRows().map { it.title } + doulistTitles() + synopsisTitles()

    // ===================== 仓库里的另外两件生成件 =====================
    // 解析收在 [Mod1Artifacts]：教材派生表与回测报告在两个出包门测试类里都要读，
    // 各写一遍就等于给「跨件互校」留一条缝——改一处漏一处，门禁会悄悄变成自说自话。

    /** 教材派生表尾部的冲突剔除题名（正负两边都不进教材的那几部） */
    private fun textbookConflicts(): List<String> = Mod1Artifacts.corpusConflicts()

    /**
     * 教材两层的打分输入（题名 + 现 join 的简介）：join 的尺收在 [Mod1Artifacts.textbookInputs]，
     * 两个出包门类共用同一份——一边按简介打分、一边按题名打分是最难看的门禁漂移。
     */
    private fun textbookInputs(): Pair<List<FilterInput>, List<FilterInput>> = Mod1Artifacts.textbookInputs()

    // ===================== 门 =====================

    /**
     * 体积与特征表预算。**预算不许写死任何一个总数**（v1 时代的 1500 写过、v2 时代的 3500 也想过）：
     * 名额是模型自己在 meta 里声明的（`max_features` = 题名通道、`d_max_features` = 简介通道），
     * 这里读它、再按命名空间现数两边各自自比。
     *
     * 为什么不自比就会互相冒充：钉死一个总数的话，「教材变了但没重训」与「重训了但预算被吃满」
     * 会红在同一句话上；而 meta 是 `train` 现场写的，读 meta 自比只回答一件事——**出货的表有没有超出它自己声明的名额**。
     * 牙还在：超了立刻红，且消息里印的是两个通道各自的实数与名额。
     */
    @Test
    fun `随包模型出厂即关闭，体积与特征表都达标`() {
        assertTrue("没有随包模型：先跑 bash ./gradlew --offline :tools:trainer:train", modelFile.isFile)
        val m = shipped()
        assertEquals("出厂阈值必须是不可达的那一个", FilterModel.DISABLED_THRESHOLD, m.blockThreshold, 1e-9)
        assertFalse("阶段二不许随包开启", m.blockingEnabled)
        assertTrue("特征表为空＝模型没长出来", m.weights.isNotEmpty())

        val tBudget = m.meta["max_features"]?.toIntOrNull()
            ?: error("模型 meta 读不出题名通道名额 max_features：${m.meta.keys}")
        val dBudget = m.meta["d_max_features"]?.toIntOrNull()
            ?: error("模型 meta 读不出简介通道名额 d_max_features：${m.meta.keys}")
        val tCount = m.weights.keys.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }
        val dCount = m.weights.keys.count { it.startsWith(FilterFeatures.DESC_PREFIX) }
        assertEquals("每条特征都必须落在两个命名空间之一里", m.weights.size, tCount + dCount)
        assertTrue("题名通道超出自身名额 $tBudget：实收 $tCount 片", tCount <= tBudget)
        assertTrue("简介通道超出自身名额 $dBudget：实收 $dCount 片", dCount <= dBudget)
        assertTrue("特征表超出 t + d 预算 ${tBudget + dBudget}：实收 ${m.weights.size} 片", m.weights.size <= tBudget + dBudget)
        assertTrue("模型 ${modelFile.length()} B 超过 131072 B 上限", modelFile.length() <= 131072L)
    }

    /**
     * spec §11.3 门槛②的原话只有「**正样本口径未变**」。实现曾经把它翻译成"计数钉死 879"，
     * 于是任何一次合法清退都会把它顶红。这条是它的真义，且**解释白名单的键是 (题名, 年份)**：
     *
     * - 教材正样本必须与**片库现折出来的那一份**逐条相等（题名、年份都对得上）——
     *   教材教的还活着、片库改了的教材跟上了、折叠与剔除用的是同一把尺，三件事一次问完；
     * - 「豆瓣已核实非红」的剔除清单必须**逐对命中活条目**（一对命中 0 行 = 片库换代、清单过期，当场红）；
     * - 剔除**按对不按名**：清单里那一年的同名片若还有别的活年份，那些年份必须仍在教材里
     *   （《面具》2002 被剔、《面具》2018 仍进教材就是这一条的形状）；
     * - 剩下的多出来者只有一种合法解释：冲突剔除（派生表尾部的成对清单）。
     *
     * 为什么键不能只写题名：2026-10-28 那批 8 部剔除里《面具》有两行活条目，只比题名的白名单要么
     * 把还在教的那条也一并放过（门变钝），要么对不上（门误红）。名单本身从派生表头部现读——
     * 那行字由训练器从 `EXCLUDED_POSITIVES` 现场写出，所以读它就是与那份名单同源，测试里一条都不抄。
     */
    @Test
    fun `正样本口径未变：教材教的都还活着，片库多出来的都有冲突记录`() {
        val excluded = Mod1Artifacts.corpusExcludedPositives()
        assertTrue("派生表头部读不出「剔除正样本」清单", excluded.isNotEmpty())
        assertTrue("剔除清单里同一个题名配了两个不同年（键必须精确到 (题名, 年份)）：$excluded",
            excluded.map { VideoNormalizer.normTitle(it.first) }.distinct().size == excluded.size)

        val live = Mod1Artifacts.liveRows()
        val taught = Mod1Artifacts.corpusRows().filter { it.layer == "pos" }
        val taughtNorms = taught.map { it.normTitle }.toSet()
        val folded = Mod1Artifacts.foldedPositives(excluded)

        // 每一对剔除都必须在活条目里命中行：命中 0 行说明片库换了、清单却没跟着换
        val deadPairs = excluded.filter { e -> live.none { Mod1Artifacts.excludedHit(e, it.title, it.year) } }
            .map { "${it.first}(${it.second})" }
        assertEquals("剔除清单里有对已经在活条目里找不到落点（片库换代，清单过期）：$deadPairs", emptyList<String>(), deadPairs)

        // 剔除按对不按名：被剔那一年若还有别的活年份的同名片，那些必须仍被教材教着
        val keptSiblings = excluded.flatMap { e ->
            val norm = VideoNormalizer.normTitle(e.first)
            live.filter { VideoNormalizer.normTitle(it.title) == norm && !Mod1Artifacts.excludedHit(e, it.title, it.year) }
        }.map { VideoNormalizer.normTitle(it.title) to Mod1Artifacts.normYear(it.year) }.distinct()
        val taughtKeys = taught.map { it.normTitle to it.year }.toSet()
        val lostSiblings = keptSiblings.filterNot { it in taughtKeys }
        assertEquals("同名片未被剔的那些年份被连坐了（教材里没有它）：$lostSiblings", emptyList<String>(), lostSiblings)
        assertTrue(
            "剔除清单里没有任何「同名但另一年仍在库」的案例，按对不按名这条已经空转——得重新找案主",
            keptSiblings.isNotEmpty()
        )

        // 现折的一份 ↔ 教材正样本：逐条相等（题名、年份），空则说明折叠口径与训练侧漂了
        val missing = taught.filterNot { folded.containsKey(it.normTitle) }.map { it.title }
        assertEquals("教材正样本在片库现折的结果里找不到（片库改了没重训，或折叠口径漂了）：$missing", emptyList<String>(), missing)
        val extra = (folded.keys - taughtNorms).sorted()
        assertEquals("片库现折出的条目没进教材（冲突剔除记录没跟上）：$extra", emptyList<String>(), extra)
        val yearDiff = taught.mapNotNull { row ->
            folded[row.normTitle]?.takeIf { it.year != row.year }
                ?.let { "${row.title} 教材=${row.year} 片库=${it.year}" }
        }
        assertEquals("教材正样本的年份与片库折出来的不等：$yearDiff", emptyList<String>(), yearDiff)
        val titleDiff = taught.filter { folded[it.normTitle]?.title != it.title }.map { "${it.title} ≠ ${folded[it.normTitle]?.title}" }
        assertEquals("教材正样本首见行的题名与片库折出来的不等（折叠顺序漂了）：$titleDiff", emptyList<String>(), titleDiff)

        // 只比题名都不许放过：多出来的活条目必须有解释，而「解释」只有冲突剔除与剔除清单两种
        val conflicts = Mod1Artifacts.corpusConflicts().map { VideoNormalizer.normTitle(it) }.toSet()
        val unexplained = live.filter { row ->
            val norm = VideoNormalizer.normTitle(row.title)
            norm !in taughtNorms &&
                norm !in conflicts &&
                excluded.none { Mod1Artifacts.excludedHit(it, row.title, row.year) }
        }.map { "${it.title}(${Mod1Artifacts.normYear(it.year)})" }.distinct()
        assertEquals("片库里多出来的活条目没有任何记录解释（片库改了、教材没跟上）：$unexplained", emptyList<String>(), unexplained)

        val orphanConflicts = conflicts - live.map { VideoNormalizer.normTitle(it.title) }.toSet()
        assertEquals("冲突剔除记录指向的题名不是活条目：$orphanConflicts", emptyList<String>(), orphanConflicts.toList())
    }

    /**
     * 两份外部证据源（豆瓣双片单 / 简介总表）必须**一行都不许被解析器静默丢掉**。
     *
     * 原来这里钉的是 1501 / 1140 两个计数——证据源改行、解析器改一行，那两个数就过期，
     * 而它们过期时门红的是"读数变了"。现在改成口径自洽：**每一行都得解析出题名**，
     * 少一行就是解析器把它吞了，必须当场露头。
     */
    @Test
    fun `两份外部证据源一行都不许被解析器静默丢掉`() {
        listOf("douban_doulist_2800791.csv", "douban_doulist_108592425.csv").forEach { name ->
            val lines = File(assets, name).readLines().drop(1).filter { it.isNotBlank() }
            val dropped = lines.filter { DoubanDoulist.parseRow(it).firstOrNull()?.isNotBlank() != true }
            assertEquals("$name 里有行解析不出题名（解析器把它吞了）：${dropped.take(5)}", 0, dropped.size)
        }
        val synLines = File(assets, "douban_synopsis.tsv").readLines().filter { it.isNotBlank() }
        val synDropped = synLines.filter { line ->
            val t = line.indexOf('\t')
            (if (t <= 0) line.trim() else line.substring(0, t)).isBlank()
        }
        assertEquals("douban_synopsis.tsv 里有行取不出题名：${synDropped.take(5)}", 0, synDropped.size)
    }

    @Test
    fun `随包模型对三份正语料零误杀`() {
        val m = shipped()
        val titles = positiveTitles()
        val killed = titles.filter { m.blocked(FilterInput(it)) }.distinct()
        assertEquals("以下该留的条目被随包模型判成拦停：$killed", 0, killed.size)
    }

    /**
     * 三处互校：**随包模型 ↔ 教材派生表 ↔ 回测报告**，同一组数、同一份 md5。
     *
     * 这一条替掉了原来那枚写死的分布指纹（529/52/322/174），而且更硬：
     * 手改模型 → 模型 meta 与 md5 两处都露头；报告是上一版的 → md5 对不上；
     * 派生表与模型不同源 → 三层的行数对不上。三份都是**生成件**，谁也不用手抄第二份。
     */
    @Test
    fun `随包模型、教材派生表、回测报告三处互校`() {
        val m = shipped()
        val corpus = Mod1Artifacts.corpusRows()
        val report = Mod1Artifacts.reportTextbook()

        val pos = corpus.count { it.layer == "pos" }
        val neg1 = corpus.count { it.layer == "neg1" }
        val neg2 = corpus.count { it.layer == "neg2" }

        assertEquals("模型 meta 的 pos_count 与教材表正样本行数不符", pos, m.meta["pos_count"]?.toIntOrNull())
        assertEquals("模型 meta 的 neg1_count 与教材表层①行数不符", neg1, m.meta["neg1_count"]?.toIntOrNull())
        assertEquals("模型 meta 的 neg2_count 与教材表层②行数不符", neg2, m.meta["neg2_count"]?.toIntOrNull())
        assertEquals("模型 meta 的 feature_count 与实际片数不符", m.weights.size, m.meta["feature_count"]?.toIntOrNull())

        assertEquals("报告 §1 的正样本条数与教材表不符", pos, report[0])
        assertEquals("报告 §1 的层①条数与教材表不符", neg1, report[1])
        assertEquals("报告 §1 的层②条数与教材表不符", neg2, report[2])

        val md5InReport = Regex("- md5：\\*\\*([0-9a-f]{32})\\*\\*").find(Mod1Artifacts.reportText())?.groupValues?.get(1)
        assertEquals("报告 §7 的 md5 与盘上模型算出来的不符（模型被手改或报告过期）", Mod1Artifacts.md5(modelFile), md5InReport)
    }

    /**
     * 随包模型的**逐片出处**必须与教材派生表现算的一致，两个通道各数各的。
     *
     * 这是原「分布指纹 529/52/322/174」的语义替代，而且**不受名额截断影响**：
     * 模型文件每一行都带 `# neg=N pos=M`（训练器 render 写出来的出处计数），
     * 记的是「这一片在教材里出现于几条负样本、几条正样本」；
     * 教材派生表 + 片库简介能现算出同一个数，**逐片相等**才说明模型与教材同源。
     *
     * 三种坏法在这里露头：
     * - 改了裁决源却没重训（教材变、模型没变）→ 沾到改动的那些片对不上；
     * - 模型与教材来自两次不同的装配 → 大量片对不上；
     * - 手改模型文件里的出处计数 → 那一片对不上。
     *
     * 一次合法重训（教材变、模型变、派生表也变）一路绿——判据量的是**自洽**，不是某一天的读数。
     *
     * 口径与训练侧逐字对齐（`Learner.growWithStats` 就是这两把尺）：
     * - `t:` = `FilterFeatures.titleFeatures(title)`，**每一行都数**（生长不分路由，题名通道对全教材数）；
     * - `d:` = `FilterFeatures.synopsisFeatures(title, 简介)`，**只数有简介的行**
     *   （`featuresOf` 的 SYNOPSIS 分支 `require(简介非空)`，所以 d 通道的分母是「有简介的那批」）。
     * 简介本身从预置库现取、现折（教材派生表不带简介，那是它的形状）——正样本走「先剔后折」，
     * 负样本走「同名 + 撞年取最长」，与 `TrainingCorpus.foldLive` / `attachSynopsis` 同一把尺。
     */
    @Test
    fun `随包模型的逐片出处必须与教材派生表现算的一致`() {
        val provenance = shippedProvenance()
        assertTrue("随包模型里一片出处计数都没有（模型文件格式变了）：$modelFile", provenance.isNotEmpty())
        assertTrue(
            "模型出处计数里一条简介通道的片段都没有——d 侧这一半根本没在被测：$modelFile",
            provenance.keys.any { it.startsWith(FilterFeatures.DESC_PREFIX) }
        )

        val (posInputs, negInputs) = textbookInputs()

        val posT = HashMap<String, Int>()
        val negT = HashMap<String, Int>()
        val posD = HashMap<String, Int>()
        val negD = HashMap<String, Int>()
        fun bump(df: HashMap<String, Int>, fragments: Set<String>) = fragments.forEach { df[it] = (df[it] ?: 0) + 1 }
        posInputs.forEach { bump(posT, FilterFeatures.titleFeatures(it.title)) }
        negInputs.forEach { bump(negT, FilterFeatures.titleFeatures(it.title)) }
        posInputs.filter { it.synopsis.isNotBlank() }.forEach { bump(posD, FilterFeatures.synopsisFeatures(it.title, it.synopsis).features) }
        negInputs.filter { it.synopsis.isNotBlank() }.forEach { bump(negD, FilterFeatures.synopsisFeatures(it.title, it.synopsis).features) }

        val mismatched = provenance.entries
            .filter { (frag, counts) ->
                val negDf = if (frag.startsWith(FilterFeatures.DESC_PREFIX)) negD else negT
                val posDf = if (frag.startsWith(FilterFeatures.DESC_PREFIX)) posD else posT
                counts.first != (negDf[frag] ?: 0) || counts.second != (posDf[frag] ?: 0)
            }
            .map { (frag, counts) ->
                val negDf = if (frag.startsWith(FilterFeatures.DESC_PREFIX)) negD else negT
                val posDf = if (frag.startsWith(FilterFeatures.DESC_PREFIX)) posD else posT
                "$frag 模型[neg=${counts.first} pos=${counts.second}] 教材[neg=${negDf[frag] ?: 0} pos=${posDf[frag] ?: 0}]"
            }
            .sorted()
            .take(20)
        assertEquals(
            "随包模型与教材派生表不是同源的（改了裁决源没重训，或模型被手改）：$mismatched",
            emptyList<String>(),
            mismatched
        )
    }

    /** 模型文件里每一片的出处计数：`片段⇥权重⇥# neg=N pos=M` */
    private fun shippedProvenance(): Map<String, Pair<Int, Int>> {
        val out = LinkedHashMap<String, Pair<Int, Int>>()
        val pattern = Regex("# neg=(\\d+) pos=(\\d+)")
        modelFile.readLines(Charsets.UTF_8).forEach { raw ->
            if (!raw.contains('\t')) return@forEach
            val m = pattern.find(raw) ?: return@forEach
            out[raw.substringBefore('\t')] = m.groupValues[1].toInt() to m.groupValues[2].toInt()
        }
        return out
    }

    /**
     * 报告 §2 的整条阈值曲线，必须与随包模型在**教材正样本**上的实测**逐档相等**，
     * 「拦下负样本」那一列也一样逐档相等（分子与分母都来自报告自己）。
     *
     * 这是原分布指纹的语义版：指纹问"分布长什么样"，这条问"报告里印的每一档误杀数，
     * 是不是这个模型在这批教材正样本上真会杀出来的数"。手改模型、报告过期、教材换了模型没换，
     * 三种坏法都在这里露头；而一次合法重训（教材变、模型变、报告一起变）一路绿。
     *
     * 口径 = `Learner.curve`：`score >= 阈值`，且只对**可达档**（阈值 ≤ 1.0）计数——
     * 出厂那一行（1.01）在报告里写死为 0，app 侧不重算它。
     * 输入的简介不是抄来的：与 §1 那批行同一个 join（[textbookInputs]），
     * 所以这一条同时在钉「报告按简介打分」与「app 按同一份简介打分」两件事。
     */
    @Test
    fun `回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等`() {
        val m = shipped()
        val (positives, negatives) = textbookInputs()
        val posScores = positives.map { m.score(it) }
        val negScores = negatives.map { m.score(it) }
        val curve = Mod1Artifacts.reportCurve()
        assertTrue("报告 §2 阈值曲线读不出行", curve.isNotEmpty())

        curve.forEach { row ->
            val measuredPos = posScores.count { row.threshold <= 1.0 && it >= row.threshold }
            assertEquals(
                "阈值 ${row.threshold} 这一档：报告写误杀 ${row.killPos} 条，模型实测 $measuredPos 条",
                row.killPos, measuredPos
            )
            val measuredNeg = negScores.count { row.threshold <= 1.0 && it >= row.threshold }
            assertEquals(
                "阈值 ${row.threshold} 这一档：报告写拦下 ${row.catchNeg}/${row.negTotal} 条，模型实测 $measuredNeg 条",
                row.catchNeg, measuredNeg
            )
        }

        // 分母也必须是教材自己声明的那两个数：报告印的负样本总数 = 教材负样本层的条数
        assertEquals("报告 §2 的负样本分母与教材派生表的层数不符", negatives.size, curve.first().negTotal)
        val posCountInReport = Mod1Artifacts.reportTextbook()[0]
        assertEquals("报告 §2 曲线的正样本口径与 §1 教材规模表不符", posCountInReport, positives.size)
    }

    /**
     * 路由实读（计划 Step 8）：**走题名通道的那批，必须正好是简介有效字数不够的那批**，
     * 且三行读数（活条目 / 教材正样本 / 教材层①）与报告 §3 逐行相等。
     *
     * 这条为什么单独立一条：整条链路上「走哪一路」只由 `FilterModel.route` 一处决定，
     * 而它同时决定打分、角标文案与设置页读到的证据来源。它要是漂了（比如简介上限的截法变了、
     * 或者 `DESC_MIN_CHARS` 与路由判据不再同一把尺），报告 §2/§3 与 app 实测会各说各话，
     * 而上面那几条逐档相等的门反而会红在错误的地方。
     *
     * 「允许不逐字相等」的那半条不必放宽：app 侧喂的是**整段**简介（与 `corpus.liveRows` 同一份），
     * 两侧都以同一个常量 `Mod1Text.MAX_CHARS` 截断（SQL 侧经插值取该常量，推理侧 `take(maxChars)`），
     * 只在增补平面字符（emoji 这类占两个 UTF-16 code unit 的字）上才会差一位，而那由 `ReviewSynopsisWiringTest` 的宽度同源门看着；
     * 今天实测逐行相等，所以这里钉死相等。
     */
    @Test
    fun `路由实读：走题名通道的正好是简介有效字数不足的那批`() {
        val m = shipped()
        assertTrue("模型没有简介通道，路由无从可测", m.hasDescChannel)

        // 活条目：与报告 §3「活条目 N」那一行互校（N 由报告自己印，这里现数）
        val (liveLabel, liveRouting) = Mod1Artifacts.reportRoutingLive()
        val declared = liveLabel.filter(Char::isDigit).toIntOrNull()
            ?: error("报告 §3 的活条目行没把条数写在标签里：$liveLabel")
        val live = Mod1Artifacts.liveRows()
        assertEquals("报告 §3 印的活条目条数与片库现数的不等", declared, live.size)
        val liveInputs = live.map { FilterInput(it.title, it.description) }
        val liveD = liveInputs.count { m.channelOf(it) == FilterChannel.SYNOPSIS }
        assertEquals("活条目走简介通道的条数与报告 §3 不符", liveRouting.first, liveD)
        assertEquals("活条目走题名通道的条数与报告 §3 不符", liveRouting.second, live.size - liveD)

        // 判据本身：走题名 ⇔ 简介有效字数不足 DESC_MIN_CHARS（等价，一条都不许多走或少走）
        val shortDesc = liveInputs.filter {
            FilterFeatures.synopsisFeatures(it.title, it.synopsis).effectiveChars < FilterFeatures.DESC_MIN_CHARS
        }.toSet()
        val routedTitle = liveInputs.filter { m.channelOf(it) == FilterChannel.TITLE }.toSet()
        assertEquals("走题名通道的不是「简介有效字数不足」那批（路由判据与 DESC_MIN_CHARS 漂了）", shortDesc, routedTitle)

        // 教材两行：与报告 §3 的另外两行互校，用的正是 §2 那份 join
        val routing = Mod1Artifacts.reportRouting()
        val (positives, negatives) = textbookInputs()
        val pos = positives.count { m.channelOf(it) == FilterChannel.SYNOPSIS }
        val neg = negatives.count { m.channelOf(it) == FilterChannel.SYNOPSIS }
        val posRow = routing["教材正样本"] ?: error("报告 §3 没有「教材正样本」那一行")
        assertEquals("教材正样本走简介通道的条数与报告 §3 不符", posRow.first, pos)
        assertEquals("教材正样本走题名通道的条数与报告 §3 不符", posRow.second, positives.size - pos)
        val negRow = routing.entries.first { it.key.startsWith("教材层") }.value
        assertEquals("教材层①走简介通道的条数与报告 §3 不符", negRow.first, neg)
        assertEquals("教材层①走题名通道的条数与报告 §3 不符", negRow.second, negatives.size - neg)
    }

    /**
     * 分布不许是退化的：模型必须真的在**分级**，不是"命中就 1.0、不命中就 0.5"的二值表。
     *
     * 负向对照是上半句的牙：把权重表整体压平成"每片都算 1.0"（等价于模型退回只会数命中个数），
     * 同一批名单的分布必须**对不上**。还照样对得上，就说明这条量的是语料不是模型。
     */
    @Test
    fun `正语料的分数分布不是退化的：压平权重表必须改变它`() {
        val m = shipped()
        val titles = positiveTitles()
        val d = distribution(m, titles)
        assertTrue("正语料上至少要有一条命中片段（命中数 ${d[0]}）", d[0] >= 1)
        assertTrue("正语料上至少要有两种不同分数（分布宽度 ${d[1]}）：全是一个值说明模型没在分级", d[1] >= 2)

        val flat = distribution(m.copy(weights = m.weights.mapValues { 1.0 }), titles)
        assertNotEquals("压平权重表都动不了分布，说明这条判据量的是语料不是模型", d, flat)
    }

    /**
     * 「关闭值只能取 >1.0」的实据：`block_threshold = 1.00` 是**可达**档位，
     * 出厂值必须留在 1.01 那一侧（`blockingEnabled` 用 `<= MAX_SCORE` 也对——1.0 ��须算开启）。
     *
     * 1.00 到底误杀几条，是**当前模型的读数**，报告 §2 那一行印着（上一条已把它与实测钉成相等），
     * 门禁不再替它抄一份副本：抄了就会在任何一次重训后过期，而过期的是"读数变了"不是"内容错了"。
     */
    @Test
    fun `阈值 1_00 是可达档，出厂值必须留在 1_01 那一侧`() {
        val m = shipped()
        val atOne = m.copy(blockThreshold = 1.0)
        assertTrue("1.0 会被 blockingEnabled 判成开启（这正是它不能当关闭值的原因）", atOne.blockingEnabled)
        assertFalse("出厂阈值 1.01 不可达（阶段二关闭）", m.blockingEnabled)
        assertEquals("出厂阈值必须就是那个不可达的值", FilterModel.DISABLED_THRESHOLD, m.blockThreshold, 1e-9)
    }

    /** 分布指纹：命中至少一个特征片的条数、不同分数取值数、≥0.90 条数、≥0.99 条数 */
    private fun distribution(m: FilterModel, titles: List<String>): List<Int> {
        val scores = titles.map { m.score(FilterInput(it)) }
        return listOf(
            titles.count { m.topReason(FilterInput(it)) != null },
            scores.distinct().size,
            scores.count { it >= 0.9 },
            scores.count { it >= 0.99 }
        )
    }

    /**
     * 上一条的空转守卫：阈值压到可达，同一批名单必须**全红**。
     * 全红这件事是算术，但下界不在 0.0，而在 **0.5**：随包模型的权重全为正（`Learner.grow` 只留
     * `weight > 0`，`FilterModel.parse` 再筛一道 `w > 0.0`），所以 `z >= 0`、`score >= 0.5` 恒成立。
     * 这条实测就是它：同一批名单里 `score >= 0.5` 的正好是全部行数。
     * 换句话说 `blocked()` 真正能用的档位只有 `(0.5, 1.0]`，阈值取 0.5 或以下是"谁都拦"，不是"拦得准"。
     * 所以这条证明的是 `blocked()` 真的在按阈值判（含那层由阈值派生的开关），
     * **不**证明模型对这批名单有任何分辨力；分辨力的问题在 §1–§2 里已经交出去待裁。
     */
    @Test
    fun `负向对照：阈值压到可达，同一批名单必须全部变红`() {
        val live = shipped().copy(blockThreshold = 0.0)
        assertTrue(live.blockingEnabled)
        val titles = positiveTitles()
        assertEquals(
            "这条对不上就说明 blocked() 根本没在按阈值判——上一条的零误杀是假绿",
            titles.size, titles.count { live.blocked(FilterInput(it)) }
        )
        assertEquals("权重全正 ⇒ score 下界是 0.5 不是 0.0", titles.size, titles.count { shipped().score(FilterInput(it)) >= 0.5 })
    }

    /**
     * 训练侧与推理侧必须活在同一个特征域里——**两个命名空间各有各的尺**，一条都不许放行：
     *
     * - `t:` = 归一题名的连续片段。键过 `normTitle` 必须不变样（繁简、大小写、标点没归一的片段，
     *   推理侧永远命中不了），而且长度落在 2..4；
     * - `d:` = 简介按字母表切段后的片段，**保留原大小写**（`normTitle` 会把字母压小写，所以不能拿它量 d）。
     *   这里的尺是「推理侧现算一遍产不产得出这一片」：把片段塞进一段够长的填充简介，
     *   让 `synopsisFeatures` 走完全套处理（截断、去 HTML、剥片名、按字母表切段），
     *   产不出来说明模型里那片是训练侧另一套口径长出来的（带标点、带实体名、或者前缀写错）。
     *
     * 计划正文给 d 分支写的是 `-> false`（直接放过）。那等于两个通道里较宽的那个**没有尺**：
     * 简介侧漂了口径这门永远绿。上面那把「现算一遍」的尺与 `t:` 同一形状，实测 0 条误报，
     * 而接线前它把 2000 条 `d:` 片段全数出来过（`训练与推理的特征口径漂移了：[d:Jo, …]`）。
     */
    @Test
    fun `模型里每个特征都是推理侧产得出的归一片段`() {
        val filler = "剧情简介测试填充"
        val bad = shipped().weights.keys.filter { key ->
            val frag = key.substringAfter(':')
            if (frag.length !in 2..4) return@filter true
            when {
                key.startsWith(FilterFeatures.TITLE_PREFIX) ->
                    VideoNormalizer.normTitle(frag) != frag || FilterFeatures.of(frag).isEmpty()
                key.startsWith(FilterFeatures.DESC_PREFIX) ->
                    FilterFeatures.synopsisFeatures("", filler + frag + filler).features.none { it == key }
                else -> true
            }
        }
        assertEquals("训练与推理的特征口径漂移了：$bad", emptyList<String>(), bad)
    }

    /**
     * assets 卫生：`-wal/-shm/-journal` 一旦被直开读库长出来就会打进 APK。
     * 计划正文（2026-10-13）写这条时它是红的——assets 里既存 `redtv.db-wal`(0 B) 与 `redtv.db-shm`(32768 B)，
     * 不是本计划造的。**用户已明确授权删除**，开工前已删掉，所以今天应当直接绿。
     * 不许为了转绿放宽本条；若它变红，先查是谁直开了 assets 库（只许复制副本再开）。
     */
    @Test
    fun `assets 目录不许有 sqlite 残留文件`() {
        val strays = assets.listFiles().orEmpty()
            .filter { it.name.contains(".db-") }
            .map { "${it.name} (${it.length()} B)" }
            .sorted()
        assertEquals("这些文件会被打进 APK：$strays", emptyList<String>(), strays)
    }
}
