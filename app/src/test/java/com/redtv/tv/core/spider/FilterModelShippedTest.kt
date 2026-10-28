package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 随包模型的出包门。**判据一律语义化**：不再有第二份写死的读数。
 *
 * 为什么不再钉数：这门曾经钉着「预置片库活条目 879」和「分布指纹 529/52/322/174」。
 * 人工裁决本来就要改片库、改教材、改模型——钉的是某一天的读数，于是「裁决 → 重训 → 门禁全绿」
 * 这条闭环在第一次合法裁决之后��断了：门红的是"读数变了"，不是"内容错了"，而重训恰恰是让它变的那一步。
 * 2026-10-28 起只钉**跨件互校**与**自洽**：
 *
 * - 片库活条目 ↔ 教材正样本：**集合关系**（教材还在教的必须仍是活条目；片库里多出来的必须有冲突记录解释）；
 * - 豆瓣双片单 / 简介总表：**一行都不许被解析器静默丢掉**；
 * - 随包模型 ↔ 教材派生表 ↔ 回测报告：同一组数（pos/neg1/neg2/特征数）、同一份模型 md5；
 * - 回测报告 §2 的整条阈值曲线 ↔ 随包模型在教材正样本上的实测：**逐档相等**。
 *
 * 这四条合起来替掉了原来那枚分布指纹，而且更硬：手改模型、报告过期、教材与片库脱节，
 * 三种坏法一种都放不过；而一次合法人工裁决走完重训，一路绿。
 *
 * 数字还在报告里，但**报告是生成的、模型是生成的、派生表也是生成的**——三份生成件互校，
 * 比任何手抄的第二份副本都可靠。
 */
class FilterModelShippedTest {

    private val assets by lazy {
        val dir = listOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
        dir
    }

    private val modelFile = File(assets, FilterModel.ASSET)

    /** 每次现读，不缓存：T5 重训完立刻就能验，不留"跑过旧模型"的绿 */
    private fun shipped(): FilterModel = FilterModel.parse(modelFile.readText(Charsets.UTF_8))

    private data class Row(val title: String, val active: Boolean)

    /** 副本打开：只读直开 assets/redtv.db 会长出 -wal/-shm 被打进 APK（已踩五次） */
    private fun library(): List<Row> {
        val copy = File.createTempFile("redtv-shipped", ".db").apply { deleteOnExit() }
        File(assets, "redtv.db").copyTo(copy, overwrite = true)
        val url = "jdbc:sqlite:" + copy.path.replace('\\', '/')
        return DriverManager.getConnection(url).use { c ->
            c.prepareStatement("SELECT title, deleted, status FROM tb_video").use { ps ->
                ps.executeQuery().let { rs ->
                    buildList {
                        while (rs.next()) {
                            add(Row(rs.getString(1) ?: "", rs.getInt(2) == 0 && rs.getInt(3) == 1))
                        }
                    }
                }
            }
        }
    }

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

    /** 三份「都该留着」的语料拼成的名单，不去重（口径与 RedLineWordCollateralTest 一致：行数就是那些数） */
    private fun positiveTitles(): List<String> =
        library().filter { it.active }.map { it.title } + doulistTitles() + synopsisTitles()

    // ===================== 仓库里的另外两件生成件 =====================
    // 解析收在 [Mod1Artifacts]：教材派生表与回测报告在两个出包门测试类里都要读，
    // 各写一遍就等于给「跨件互校」留一条缝——改一处漏一处，门禁会悄悄变成自说自话。

    /** 教材派生表的正样本题名（折叠后） */
    private fun textbookPositives(): List<String> = Mod1Artifacts.corpusTitles("pos")

    /** 教材派生表尾部的冲突剔除题名（正负两边都不进教材的那几部） */
    private fun textbookConflicts(): List<String> = Mod1Artifacts.corpusConflicts()

    // ===================== 门 =====================

    @Test
    fun `随包模型出厂即关闭，体积与特征表都达标`() {
        assertTrue("没有随包模型：先跑 bash ./gradlew --offline :tools:trainer:train", modelFile.isFile)
        val m = shipped()
        assertEquals("出厂阈值必须是不可达的那一个", FilterModel.DISABLED_THRESHOLD, m.blockThreshold, 1e-9)
        assertFalse("阶段二不许随包开启", m.blockingEnabled)
        assertTrue("特征表为空＝模型没长出来", m.weights.isNotEmpty())
        assertTrue("特征表超出 max_features=1500：${m.weights.size}", m.weights.size <= 1500)
        assertTrue("模型 ${modelFile.length()} B 超过 131072 B 上限", modelFile.length() <= 131072L)
    }

    /**
     * spec §11.3 门槛②的原话只有「**正样本口径未变**」。实现曾经把它翻译成"计数钉死 879"，
     * 于是任何一次合法清退都会把它顶红。这条是它的真义：
     *
     * - 教材还在教的正样本，必须**仍是**片库里的活条目（被清退了却没重训 → 这里红）；
     * - 片库里多出来的活条目，必须**有冲突剔除记录**解释（片库改了、教材没跟上 → 这里红）。
     *
     * 用集合而不是计数：清退 7 条、改名 1 条、折叠掉 8 条重复，都不会让它误红；
     * 真的脱节了（教材教着一条已被判死的片子）它一定红。
     */
    @Test
    fun `正样本口径未变：教材教的都还活着，片库多出来的都有冲突记录`() {
        val taught = textbookPositives().map { VideoNormalizer.normTitle(it) }.toSet()
        val live = library().filter { it.active }.map { VideoNormalizer.normTitle(it.title) }.toSet()
        val conflicts = textbookConflicts().map { VideoNormalizer.normTitle(it) }.toSet()

        val stale = taught - live
        assertEquals("教材还在教的正样本已经不在活条目里了（清退了却没重训）：$stale", emptyList<String>(), stale.toList())

        val unexplained = live - taught - conflicts
        assertEquals("片库里多出来的活条目没有冲突记录解释（片库改了、教材没跟上）：$unexplained", emptyList<String>(), unexplained.toList())

        val orphanConflicts = conflicts - live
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
     * 随包模型的**逐片出处**必须与教材派生表现算的一致。
     *
     * 这是原「分布指纹 529/52/322/174」的语义替代，而且**不受 1500 名截断影响**：
     * 模型文件每一行都带 `# neg=N pos=M`（训练器 render 写出来的出处计数），
     * 记的是「这一片在教材里出现于几条负样本、几条正样本」；
     * 教材派生表里每条题名都能现算出同一个数，**逐片相等**才说明模型与教材同源。
     *
     * 三种坏法在这里露头：
     * - 改了裁决源却没重训（教材变、模型没变）→ 沾到改动的那些片对不上；
     * - 模型与教材来自两次不同的装配 → 大量片对不上；
     * - 手改模型文件里的出处计数 → 那一片对不上。
     *
     * 一次合法重训（教材变、模型变、派生表也变）一路绿——判据量的是**自洽**，不是某一天的读数。
     *
     * 口径：片段域只认 `FilterFeatures.of(normTitle)`，与训练侧同一把尺（`FilterFeatures` 是 app 与
     * trainer 共编的同一份源，训练侧与推理侧不会各算各的）。
     */
    @Test
    fun `随包模型的逐片出处必须与教材派生表现算的一致`() {
        val provenance = shippedProvenance()
        assertTrue("随包模型里一片出处计数都没有（模型文件格式变了）：$modelFile", provenance.isNotEmpty())

        val posDf = HashMap<String, Int>()
        val negDf = HashMap<String, Int>()
        Mod1Artifacts.corpusRows().forEach { row ->
            val df = if (row.layer == "neg1" || row.layer == "neg2") negDf else posDf
            FilterFeatures.of(VideoNormalizer.normTitle(row.title)).forEach { f ->
                df[f] = (df[f] ?: 0) + 1
            }
        }

        val mismatched = provenance.entries
            .filter { (frag, counts) ->
                counts.first != (negDf[frag] ?: 0) || counts.second != (posDf[frag] ?: 0)
            }
            .map { (frag, counts) ->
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
     * 报告 §2 的整条阈值曲线，必须与随包模型在**教材正样本**上的实测**逐档相等**。
     *
     * 这是原分布指纹的语义版：指纹问"分布长什么样"，这条问"报告里印的每一档误杀数，
     * 是不是这个模型在这批教材正样本上真会杀出来的数"。手改模型、报告过期、教材换了模型没换，
     * 三种坏法都在这里露头；而一次合法重训（教材变、模型变、报告一起变）一路绿。
     */
    @Test
    fun `回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等`() {
        val m = shipped()
        val positives = textbookPositives()
        Mod1Artifacts.reportCurve().forEach { (th, kill) ->
            val measured = positives.count { m.score(FilterInput(it)) >= th }
            assertEquals("阈值 $th 这一档：报告写误杀 $kill 条，模型实测 $measured 条", measured, kill)
        }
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
     * 训练侧与推理侧必须活在同一个特征域里。键不是 2~4 字，或者键过一遍 normTitle 会变样
     * （繁简、大小写、标点没归一），推理侧就永远命中不了它——这种模型装上去是"看着有、其实空转"。
     */
    @Test
    fun `模型里每个特征都是推理侧产得出的归一片段`() {
        val bad = shipped().weights.keys.filter {
            val ns = it.substringBefore(':', "")
            val frag = it.substringAfter(':', it)
            ns !in setOf("t", "d") || frag.length !in 2..4 ||
                VideoNormalizer.normTitle(frag) != frag || FilterFeatures.of(frag).isEmpty()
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
