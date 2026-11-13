package com.redtv.tv.core.spider

import com.redtv.tv.core.common.VideoNormalizer
import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 词表连坐核查：往排除词表里加一个词，真正的代价不是"拦住了谁"，而是
 * **"它会把哪些真红色剧一起判死"**。这句话以前只写在 VideoNormalizer 的注释里
 * （"实测零命中，不需要锚"），片库一扩、豆瓣总表一换，注释就悄悄变成谎话——
 * v16 那轮"闺秀""禁军"两个词被否，靠的正是这样一次手工核查，跑完没人能重跑。
 *
 * 这里把它变成断言：读**真实证据源**（预置片库 + 豆瓣双片单 + 简介总表），逐词统计
 * 命中了多少活条目，与基线核对。任何一方变了（加词、去锚、片库重打）都会在这里炸，
 * 并打出当下每个词各自杀了谁。加候选词时也照这条路先跑一遍，再决定收不收。
 *
 * 基线里的数字**不是"应该如此"，是"此刻如此"**：非零项是历史欠账，已被逐条确认
 * 只影响"重新采集时会被拒"，不影响已在库条目（读路径不复查存量）。
 */
class RedLineWordCollateralTest {

    private val assets by lazy {
        val dir = listOf("src/main/assets", "../../app/src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
        dir
    }

    private data class Row(val title: String, val desc: String, val active: Boolean)

    /** 副本打开：只读直开 assets/redtv.db 会长出 -wal/-shm 被打进 APK（已踩五次） */
    private fun library(): List<Row> = cached ?: readLibrary().also { cached = it }

    private fun readLibrary(): List<Row> {
        val copy = File.createTempFile("redtv-collateral", ".db").apply { deleteOnExit() }
        File(assets, "redtv.db").copyTo(copy, overwrite = true)
        val url = "jdbc:sqlite:" + copy.path.replace('\\', '/')
        return DriverManager.getConnection(url).use { c ->
            c.prepareStatement("SELECT title, description, deleted, status FROM tb_video").use { ps ->
                ps.executeQuery().let { rs ->
                    buildList {
                        while (rs.next()) {
                            val title = rs.getString(1) ?: ""
                            add(
                                Row(
                                    title = title,
                                    desc = rs.getString(2) ?: "",
                                    active = rs.getInt(3) == 0 && rs.getInt(4) == 1
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    /** 豆瓣双片单的片名（去表头、去空行） */
    private fun doulistTitles(): List<String> = listOf(
        "douban_doulist_2800791.csv", "douban_doulist_108592425.csv"
    ).flatMap { name ->
        File(assets, name).readLines().drop(1).filter { it.isNotBlank() }
            .mapNotNull { line -> DoubanDoulist.parseRow(line).firstOrNull()?.takeIf { it.isNotBlank() } }
    }

    /** 简介总表：片名 + 简介正文 */
    private fun synopsisRows(): List<Pair<String, String>> =
        File(assets, "douban_synopsis.tsv").readLines().filter { it.isNotBlank() }.map { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) line.trim() to "" else line.substring(0, tab) to line.substring(tab + 1)
        }

    private data class Hit(val title: Int, val desc: Int, val examples: List<String>)

    /**
     * 一个词在这张表里的连坐实况，判定口径与 VideoNormalizer.classify 完全一致：
     * 标题查 normTitle(剧名)，简介查 normTitle(简介)；descChecksIntro=false 即赛事闸门那种
     * "只作用标题"的表，简介命中恒为 0（这正是它存在的原因，不是漏算）
     */
    private fun hitOf(word: String, rows: List<Row>, descChecksIntro: Boolean): Hit {
        val re = Regex(word)
        val titleHits = rows.filter { it.active && re.containsMatchIn(VideoNormalizer.normTitle(it.title)) }
        val descHits = if (!descChecksIntro) emptyList() else rows.filter {
            it.active && !re.containsMatchIn(VideoNormalizer.normTitle(it.title)) &&
                re.containsMatchIn(VideoNormalizer.normTitle(it.desc))
        }
        return Hit(titleHits.size, descHits.size, (titleHits + descHits).take(3).map { it.title })
    }

    /** 把整张表的词拆出来：这些表都是 `a|b|c` 的纯交替式，出现括号就说明拆法该改了 */
    private fun alternatives(pattern: String, table: String): List<String> {
        if ('(' in pattern || ')' in pattern) {
            fail("$table 的式子里出现了分组括号，逐词核查的拆分法需要人工改，不能默默算错")
        }
        return pattern.split("|").filter { it.isNotEmpty() }.also { words ->
            words.forEach { runCatching { Regex(it) }.onFailure { fail("$table 拆出的词不是合法正则：$it") } }
        }
    }

    /** 只留下有连坐的词，按词表原顺序排，方便对着 VideoNormalizer 那一行看 */
    private fun audit(table: String, regex: Regex, rows: List<Row>, descChecksIntro: Boolean): List<String> =
        alternatives(regex.pattern, table)
            .map { word -> word to hitOf(word, rows, descChecksIntro) }
            .filter { (_, hit) -> hit.title > 0 || hit.desc > 0 }
            .map { (word, hit) -> "$word|标题${hit.title}|简介${hit.desc}|${hit.examples.joinToString(",")}" }

    @Test
    fun `三份证据源都读得到，规模对得上`() {
        val rows = library()
        assertEquals("预置片库总行", 1345, rows.size)
        // v17 三条假年重复行退成墓碑（用户原话"重复的删"）：活 879→876、墓碑 208→211；
        // v19 用户放行连坐的 3 部墓碑：《侦探成旭》两部 +《闯关东前传》回活，还原成 879/208；
        // v20 258 条裁决（111 清退 + 147 并入落败方）全是设备自采、预置库本无行，
        // 按双路口径补写 258 条合成墓碑：总行 1087→1345、墓碑 208→466，活条目 879 不动
        // v21 MOD-1 裁决副本并回主树：7 条人工判死就地退成墓碑（deleted=1 且 status=0），
        // 总行不动（1345），活 879→872、墓碑 466→473。
        // 这 7 条是活条目退墓碑，不新增行——所以总行不变、只有活/墓碑分家。
        assertEquals("预置片库活条目", 872, rows.count { it.active })
        assertEquals("预置片库墓碑", 473, rows.count { !it.active })
        assertEquals("豆瓣双片单片名行", 1501, doulistTitles().size)
        assertEquals("简介总表行", 1140, synopsisRows().size)
    }

    /**
     * 基线逐词记的是"标题命中|简介命中"。为什么允许非零：这些词是在片库成形之后才加的，
     * 存量不受影响（读路径不复查），但**它们今天重新采集会被自己杀掉**——这是欠账，不是正常态。
     * 数字一变就是"有人加词没核过连坐"或"片库换了"，两种都必须显式确认。
     *
     * v18 那两项 +1（爱情 56→57、婚 79→80）属后者：空简介按豆瓣总表回填后，《大镇反》的
     * "反特＋爱情"、《五号特工组2》的"婚礼的当天"这类真文案进了简介侧。回填的判据是剧名，
     * 不是词表——它只是让这两笔本来就存在的连坐多露了一条，没有新增越界。
     *
     * v21 MOD-1 裁决副本并回主树那 7 条清退，只降不升：婚 80→78（《凯旋在子夜》《烽火线》
     * 的简介里带"婚"）、暗恋 12→11（《上海，上海》的简介里带"暗恋"）——被清退的条目退出活集合，
     * 连坐基线跟着缩，说明这批清退顺带带走了几条"今天重新采集会被自己杀掉"的存量。
     */
    @Test
    fun `体裁排除词的连坐实况与基线一致`() {
        val rows = library()
        assertEquals(
            listOf(
                "爱情|标题2|简介57|我的爱情撞上了战争,延安爱情,谍战古山塘",
                "恋爱|标题0|简介3|利剑,秘密列车,光荣岁月",
                "暗恋|标题0|简介11|红色电波,内线前传,古城谍影",
                "告白|标题0|简介1|双枪老太婆传奇",
                "相亲|标题0|简介2|绝地枪王2,小妮扛枪",
                "婚|标题0|简介78|神枪,重庆谍战,红色电波",
                "偶像|标题0|简介2|战火中青春,最后一张签证",
                "甜|标题0|简介3|红色追剿1949,我爷爷和奶奶的故事,战火中青春",
                "都市|标题0|简介5|狙击部队,谍影重重之上海,和平卫士"
            ),
            audit("NEGATIVE_TITLE", VideoNormalizer.NEGATIVE_TITLE, rows, descChecksIntro = true)
        )
    }

    @Test
    fun `赛事词的连坐实况与基线一致`() {
        val rows = library()
        assertEquals(
            emptyList<String>(),
            audit("SPORT_TITLE", VideoNormalizer.SPORT_TITLE, rows, descChecksIntro = false)
        )
    }

    /**
     * 预告物料表按用户的"名称带预告片的一律不要"收成只作用标题。这里核的是它**两面都零连坐**：
     * 标题侧零命中，说明现有 876 条活条目一部都不受影响；简介侧也零命中，
     * 说明"只作用标题"这条取舍今天没有额外代价——哪天简介里开始大量出现"预告片"字样，
     * 这张表维持只作用标题的口径就是有意为之，而不是碰巧
     */
    @Test
    fun `预告物料词的连坐实况与基线一致`() {
        assertEquals(
            emptyList<String>(),
            audit("TRAILER_TITLE", VideoNormalizer.TRAILER_TITLE, library(), descChecksIntro = true)
        )
    }

    @Test
    fun `标题黑名单的连坐实况与基线一致`() {
        val rows = library()
        assertEquals(
            listOf(
                "斯大林格勒|标题0|简介1|宜昌保卫战",
                "木兰|标题0|简介2|岛城风云,憨媳从军",
                "鬼子来了|标题0|简介1|心如铁",
                "解放[2-5]|标题0|简介1|七十七封阵亡通知书",
                "一九四四|标题0|简介2|我的抗战之铁血轻奇兵,战火中的花蕾",
                "一代人|标题0|简介1|和平卫士",
                "一代枭雄|标题0|简介1|桥隆飙",
                "至死不渝|标题0|简介1|江阴要塞",
                "蛙女|标题0|简介1|终结杉计划",
                "生死连|标题0|简介1|战天狼",
                "士兵突击|标题0|简介1|反抗之真心英雄"
            ),
            audit("TITLE_BLACKLIST", VideoNormalizer.TITLE_BLACKLIST, rows, descChecksIntro = true)
        )
    }

    /**
     * 《川军团血战到底》：豆瓣双片单都在列（2011、8.3 分、七七事变国共共同抗战），19 站全量重扫
     * 有 14 家源供得上、年份对得齐，却一行都采不进来——黑名单里那个没锚的"血战到底"把它连坐了。
     * 而片单和预置库里都没有一部题名就叫《血战到底》的片，这个裸词今天只有代价、没有收益。
     */
    @Test
    fun `片单内的川军团血战到底不被血战到底裸词判死`() {
        assertFalse(VideoNormalizer.isBlacklisted("川军团血战到底"))
    }

    /**
     * 连坐真正的判据不是"这词在库里杀了几条"，而是**"它杀的是不是它自己点名的那部"**。
     * 上面的标题核查有个结构性盲区：审计语料是**已入库**的 1345 行，而采集目标恰恰还没入库——
     * "血战到底"当年标题侧零命中就这么收了，《川军团血战到底》却在片单里等着被它挡掉。
     *
     * 这里换成拿豆瓣片单核：一个词若命中某条片单题名、却 MatchEntire 不上这条题名本身，
     * 就是借别的片名的名字判死了它。**期望值是空集**：v5 时代还允许"母名盖住同族续作"，
     * 2026-10-11 用户逐个放行那 5 部之后，这条捷径也不再允许——词表里任何一词都只能杀它点名的整名，
     * 多出一条就是有人又加了没锚的词。
     */
    @Test
    fun `黑名单词只杀它点名的那片`() {
        val words = alternatives(VideoNormalizer.TITLE_BLACKLIST.pattern, "TITLE_BLACKLIST")
        val collaterals = doulistTitles().distinct()
            .filter { VideoNormalizer.isBlacklisted(it) }
            .filter { title ->
                val norm = VideoNormalizer.normTitle(title)
                val matched = words.filter { Regex(it).containsMatchIn(norm) }
                matched.none { Regex(it).matchEntire(norm) != null }
            }
        assertEquals(emptyList<String>(), collaterals.sorted())
    }

    /**
     * F3 防回采：v16 时点的 208 条墓碑里真会回来的只有这 15 部——既过不了单集闸（多集，或 2026 豁免的单集），
     * 又没有同名活剧集顶着形态闸。其余 65 条已被形态闸门兜住，不必按名收紧；
     * 而通用"墓碑同名即拒"会把长征1996/地道战/地雷战/英雄虎胆这类只因电影形态被退的经典红色片
     * 永久锁死，所以这里只逐条点名。
     * 《中国远征军》故意不在名单内：它与库里那条活条目（2011 版）同名，裸词连坐 1 标题 + 8 简介，
     * 锚死整名照样杀掉那条活的——v15 的裁决记在 RedLinePurgeMigration 里。
     */
    @Test
    fun `防回采名单逐条钉住那 15 部墓碑`() {
        val tombstones = listOf(
            "特战英雄榜", "熔城", "四渡", "马背上的银行", "地道女英雄",
            "有朋自远方来第5季", "有朋自远方来第五季", "聪明的顺溜之雄鹰小子 第二季", "醒来2026",
            "辛亥革命", "从乱葬岗到幽冥之主", "关索岭", "古寨枪声", "八面埋伏2026（预告片）", "烟烽未尽"
        )
        val rows = library()
        tombstones.forEach { title ->
            val norm = VideoNormalizer.normTitle(title)
            assertTrue(
                "「$title」须仍是预置库里的一条墓碑，否则这条点名就失去了依据",
                rows.any { !it.active && VideoNormalizer.normTitle(it.title) == norm }
            )
            assertTrue("「$title」应被防回采黑名单判死", VideoNormalizer.isBlacklisted(title))
        }
        assertFalse(
            "《中国远征军》不收：活标题 1（库里 2011 版）/活简介 8/豆瓣片单 2/简介总表 7",
            VideoNormalizer.isBlacklisted("中国远征军")
        )
    }

    /**
     * 复查页的"题名 ≥12 字就标红"建立在一条实测上：活条目最长题名 11 字，所以它对存量零连坐。
     * 哪天库里真出现 12 字的红色剧，这条先炸——免得那条标红悄悄变成天天见的噪音，人就不看了。
     */
    @Test
    fun `长标题警报线对存量零连坐`() {
        assertEquals(
            "活条目里最长的归一题名（警报线定在 12 字，须高于这个数）",
            11, library().filter { it.active }.maxOf { VideoNormalizer.normTitle(it.title).length }
        )
    }

    /**
     * v16 那轮"闺秀""禁军"被否、"远征军"不能收紧，三条依据都要成立到今天。
     * 哪个依据哪天不成立了（比如总表换了版本），就是重新评估这几个词的时机——
     * 而不是让它作为一句注释永远挂在代码里。
     */
    @Test
    fun `被否决的候选词至今仍有连坐依据`() {
        val rows = library()
        val doulist = doulistTitles().map { SynopsisGate.normalize(it) }
        val synopsis = synopsisRows().map { SynopsisGate.normalize(it.second) }
        val activeDescs = rows.filter { it.active }.map { VideoNormalizer.normTitle(it.desc) }

        fun contains(texts: List<String>, word: String) = texts.count { it.contains(word) }

        assertAtLeast("闺秀", "豆瓣简介总表", contains(synopsis, "闺秀"), 1)
        assertAtLeast("禁军", "活条目简介", contains(activeDescs, "禁军"), 1)
        assertAtLeast("远征军", "豆瓣片单片名", contains(doulist, "远征军"), 1)
        assertAtLeast("远征军", "活条目简介", contains(activeDescs, "远征军"), 10)
    }

    private fun assertAtLeast(word: String, source: String, actual: Int, min: Int) {
        if (actual < min) {
            fail("「$word」不收进词表的依据是「$source 里有它在用的真红色剧」，现在只查到 $actual 条" +
                "（基线 ≥$min）——这条否决需要重新评估了")
        }
    }

    companion object {
        /** JUnit 每个用例新建实例，而 1345 行 × 194 词的扫描不该重复付；整类共用一次读库 */
        private var cached: List<Row>? = null
    }
}
