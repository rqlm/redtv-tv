package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 随包模型的出包门，三件缺一不可：出厂关闭、零误杀、以及「零误杀不是空转」。
 * 最后那件是本页最容易被删掉的一条测试——出厂阈值 1.01 落在 score 的上界之外（sigmoid 最高到 1.0，
 * 就是够不着 1.01），所以「谁都拦不住」这句断言**天生为真**。把它压到 0.0 还能全红，才说明链路是活的。
 *
 * 三份正语料与 RedLineWordCollateralTest 读的是同一批东西：同一份 assets、同样先复制副本再开库、
 * 同两个片单 csv、同一张简介总表，计数口径等价（879 / 1501 / 1140 与那张表当前一致）。
 * helper 本身是有意的精简件，不是逐行同形：本门只按题名打分，所以库行只取 title + 两个状态列，
 * 不像那边多带 description；简介总表多了一道空标题过滤，今天不影响计数（表里没有空题名行）。
 * 语料换源、行数悄悄变化会让这里红；纯改写 helper 的内部形状不会。
 *
 * 一句诚实话：本门**不**证明模型本身不误杀——回测报告 0.50–0.99 没有任何一档误杀为 0
 * （见 evidence/…/rulings.md §1–§2），所以哪天有人把 `block_threshold` 改成可达值，这条门必须红，
 * 而不是放它过。审查轮把这句从"口头承诺"变成了实数：`分数分布钉在实测位` 那条守着命中数/分布宽度/
 * 高分档条数，`打到恰好 1.0` 那条用真数据证明 1.00 这个"看着像关闭"的值当场就会误杀 4 条。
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

    @Test
    fun `三份正语料的规模没有悄悄变化`() {
        assertEquals("预置片库活条目", 879, library().count { it.active })
        assertEquals("豆瓣双片单片名行", 1501, doulistTitles().size)
        assertEquals("简介总表行", 1140, synopsisTitles().size)
    }

    @Test
    fun `随包模型对三份正语料零误杀`() {
        val m = shipped()
        val titles = positiveTitles()
        val killed = titles.filter { m.blocked(it) }.distinct()
        assertEquals("以下该留的条目被随包模型判成拦停：$killed", 0, killed.size)
    }

    /**
     * 上一条的门在出厂阈值下**天生为真**（`score` 是 sigmoid，上界就是 1.0，永远够不着 1.01），
     * 所以它只证明"阶段二关闭"，一点也证明不了"随包这一版模型对这三份名单还分得开"。
     * 这一条钉的是**分布指纹**（随包模型 × 本门自己的 3520 行名单，与训练器语料无关，别处的数字不作数）：
     * 换一版模型、或动一处归一化口径，这四个数就会跳，门先红——逼人重新读数、重新裁阈值，
     * 而不是让"零误杀"那句在一片退化的特征表上继续自动成立。
     * 2026-10-22 重训（池 D 36 条人工裁决并入）后的实跑读数：命中 529／宽度 52／≥0.90 322／≥0.99 174。
     * 命中数从 1046 掉到 529 不是 bug 是配额换血：1500 片的坑位满了，新模型让出 162 片通用片段
     * （海棠、飘扬、饭店、潜伏…）去换 162 片池 D 的专属片段（春的长征、731部队…）——见回测第 7 节差异清单。
     */
    @Test
    fun `随包模型在正语料上的分数分布钉在实测位`() {
        assertEquals(
            "命中数／分布宽度／≥0.90 数／≥0.99 数——对不上就要重新读数、重新裁阈值",
            listOf(529, 52, 322, 174), distribution(shipped(), positiveTitles())
        )
    }

    /**
     * 上面那条钉值的负向对照：把权重表整体压平成"每个片段都算 1.0"（等价于模型退回只会数命中个数），
     * 同一批名单的指纹必须**对不上**。还照样对得上，就说明那四个数只由语料决定、与模型好坏无关——
     * 那样的钉值等于没钉，上一条就是装饰。
     */
    @Test
    fun `钉住的分布跟着模型变：压平权重表后必须对不上`() {
        val m = shipped()
        val flat = distribution(m.copy(weights = m.weights.mapValues { 1.0 }), positiveTitles())
        assertNotEquals("压平权重表都动不了指纹，说明钉值钉的是语料不是模型", listOf(529, 52, 322, 174), flat)
    }

    /**
     * 「关闭值只能取 >1.0」的**实据**，不是算术上的嘴上说：随包模型确实把条目推到**恰好** 1.0
     * （`z` 大到 `1/(1+exp(-z))` 在 IEEE-754 下并进 1.0）。满分的是 **2 部**，在本门这份 3520 行名单里占 **4 行**。
     * 所以 `block_threshold = 1.00` 不是"关得更紧一点"，而是**当场拦停这 2 部该留的**——
     * 出厂值必须留在 1.01 那一侧，`blockingEnabled` 用 `<= MAX_SCORE` 也对（1.0 必须算开启）。
     *
     * 另一半实话一并写在这儿：训练器那份语料（871 条正样本）**一部都没有满分**，
     * 所以 `backtest.md` 第 2 节 1.00 那行印的是「误杀 0／拦下 34/210」（2026-10-22 池 D 并入后的读数）。两个数都是真的，
     * 只在各自那份语料上成立——**"1.00 零误杀"是教材的性质，不是阈值的性质**。
     * 取不取这一档由用户裁（`rulings.md` 第 1 节），本门只负责把两边的读数都钉住、不许替它签字。
     */
    @Test
    fun `正语料里确实有条目打到满分：所以阈值取满值不是安全的关闭值`() {
        val m = shipped()
        val saturated = positiveTitles().filter { m.score(it) == 1.0 }
        assertEquals("打到恰好 1.0 的题名（去重）", listOf("来不及说我爱你", "铁甲舰上的男人们"), saturated.distinct())
        assertEquals("同一批题名在这份名单里占的行数", 4, saturated.size)
        val atOne = m.copy(blockThreshold = 1.0)
        assertTrue("1.0 会被 blockingEnabled 判成开启（这正是它不能当关闭值的原因）", atOne.blockingEnabled)
        assertEquals("阈值 1.00 下被拦停的行数", 4, positiveTitles().count { atOne.blocked(it) })
    }

    /** 分布指纹：命中至少一个特征片的条数、不同分数取值数、≥0.90 条数、≥0.99 条数 */
    private fun distribution(m: FilterModel, titles: List<String>): List<Int> {
        val scores = titles.map { m.score(it) }
        return listOf(
            titles.count { m.topReason(it) != null },
            scores.distinct().size,
            scores.count { it >= 0.9 },
            scores.count { it >= 0.99 }
        )
    }

    /**
     * 上一条的空转守卫：阈值压到可达，同一批名单必须**全红**。
     * 全红这件事是算术，但下界不在 0.0，而在 **0.5**：随包模型的权重全为正（`Learner.grow` 只留
     * `weight > 0`，`FilterModel.parse` 再筛一道 `w > 0.0`），所以 `z >= 0`、`score >= 0.5` 恒成立。
     * 这条实测就是它：同一批 3520 行名单里 `score >= 0.5` 的正好是 3520 行。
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
            titles.size, titles.count { live.blocked(it) }
        )
        assertEquals("权重全正 ⇒ score 下界是 0.5 不是 0.0", titles.size, titles.count { shipped().score(it) >= 0.5 })
    }

    /**
     * 训练侧与推理侧必须活在同一个特征域里。键不是 2~4 字，或者键过一遍 normTitle 会变样
     * （繁简、大小写、标点没归一），推理侧就永远命中不了它——这种模型装上去是"看着有、其实空转"。
     */
    @Test
    fun `模型里每个特征都是推理侧产得出的归一片段`() {
        val bad = shipped().weights.keys.filter {
            it.length !in 2..4 || VideoNormalizer.normTitle(it) != it || FilterFeatures.of(it).isEmpty()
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
