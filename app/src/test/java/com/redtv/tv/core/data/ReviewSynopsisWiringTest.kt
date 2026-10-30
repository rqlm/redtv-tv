package com.redtv.tv.core.data

import com.redtv.tv.core.spider.FilterChannel
import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.FilterSuspect
import com.redtv.tv.core.spider.Mod1Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 「复查这一条链把简介喂进模型」的接线守卫。
 *
 * 为什么用源码文本 + 预置片库副本真跑，而不是行为断言：`LocalRepository` 与 `Daos` 是 Android
 * 接线（Room + Context），本仓的 JVM 单测没有那套基建（见计划 Global Constraints #8），
 * 手法与 `BlockedRowsSqlTest` / `LibraryBackupRowProbeGuardTest` 同一份——
 * Room 的 `@Query` 带命名参数，JVM 侧执行不了，这里跑同一语义的手写版，
 * 再配一句「Daos.kt 源码里必须原样出现这段投影」的守卫：两份一旦漂移，守卫先红。
 *
 * 这条链上有两处**必须同时动**的地方，漏一处的后果都是"页面上写着 3 部、进去却是空的"：
 * - `getReviewKeys`（设置页计数的扫描窗）与 `getReviewRows`（队列那一页）必须是**同一段谓词、同一个简介宽度**；
 *   计数现在也要按简介打分，简介一截短，同一个条目在两条路上就能算出两个通道。
 * - 两处打分点都必须带简介，`ReviewItemDto` 必须带上证据来源，页面那句角标才知道该写「简介里的」还是「题名里的」。
 */
class ReviewSynopsisWiringTest {

    private fun repoSource(rel: String): String =
        listOf("src/main/java/com/redtv/tv/core/data/$rel", "app/src/main/java/com/redtv/tv/core/data/$rel")
            .map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 $rel，守卫失效")

    private val daoSource by lazy {
        listOf("src/main/java/com/redtv/tv/core/data/local/Daos.kt",
            "app/src/main/java/com/redtv/tv/core/data/local/Daos.kt")
            .map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 Daos.kt，守卫失效")
    }

    /** [fn] 这一条 @Query 的原文：从它上面最近的一个 `@Query` 切到函数声明那一行 */
    private fun queryOf(fn: String): String {
        val at = daoSource.indexOf("suspend fun $fn(")
        check(at >= 0) { "Daos.kt 里找不到 $fn，守卫失效" }
        val start = daoSource.lastIndexOf("@Query", at)
        check(start >= 0) { "$fn 上面没有 @Query，守卫失效" }
        return daoSource.substring(start, at)
    }

    /** `SUBSTR(v.description, 1, N) AS synopsis` 里的那个 N（一列简介投影在一段查询里只许出现一次） */
    private fun synopsisWidths(query: String): List<String> =
        Regex("""SUBSTR\(v\.description, 1, (\d+)\) AS synopsis""").findAll(query)
            .map { it.groupValues[1] }.toList()

    private val assets by lazy {
        listOf("src/main/assets", "app/src/main/assets").map(::File)
            .firstOrNull { it.isDirectory } ?: error("找不到 assets 目录，测试须从 app 模块根跑")
    }

    /** 只读预置片库**副本**：直开 assets 里的库会长出 -wal/-shm 被打进 APK（已踩五次） */
    private fun <T> withLibrary(block: (java.sql.Connection) -> T): T {
        val copy = File.createTempFile("redtv-wiring", ".db").apply { deleteOnExit() }
        File(assets, "redtv.db").copyTo(copy, overwrite = true)
        return DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use(block)
    }

    // ===================== DAO：计数窗口也带简介，且与队列窗口同宽 =====================

    @Test
    fun `计数窗口必须投影简介一列`() {
        val keys = synopsisWidths(queryOf("getReviewKeys"))
        assertEquals(
            "getReviewKeys 必须把简介取进投影（SUBSTR(v.description, 1, N) AS synopsis），实际读到 $keys",
            1, keys.size
        )
        assertTrue("Daos.kt 里没有 data class ReviewKeyRow(，守卫失效", daoSource.contains("data class ReviewKeyRow("))
        val keyRow = daoSource.substringAfter("data class ReviewKeyRow(").substringBefore("\n)")
        assertTrue(
            "ReviewKeyRow 必须有 synopsis 这一列（@ColumnInfo(name = \"synopsis\") val synopsis: String?），读到：$keyRow",
            keyRow.contains("""@ColumnInfo(name = "synopsis")""") && keyRow.contains("val synopsis: String?")
        )
    }

    @Test
    fun `计数窗口与队列窗口的简介宽度必须逐字相同`() {
        val rows = synopsisWidths(queryOf("getReviewRows"))
        val keys = synopsisWidths(queryOf("getReviewKeys"))
        assertEquals(
            "两条投影的简介宽度不一样：同一个条目在设置页与复查页能算出两个通道的分（页面上写着 3 部、进去是空的）",
            rows, keys
        )
    }

    /** 谓词漂移守卫：计数窗口与队列窗口除投影列数外必须是同一段 WHERE/ORDER/LIMIT */
    @Test
    fun `计数窗口与队列窗口是同一段谓词`() {
        val predicate = "WHERE v.deleted = 0 AND v.status = 1 AND v.create_time > :sinceMs"
        val order = "ORDER BY v.create_time ASC LIMIT :limit"
        assertTrue("getReviewRows 的谓词漂了", queryOf("getReviewRows").contains(predicate) && queryOf("getReviewRows").contains(order))
        assertTrue("getReviewKeys 的谓词漂了（计数与队列必须同扇窗）", queryOf("getReviewKeys").contains(predicate) && queryOf("getReviewKeys").contains(order))
    }

    /**
     * 真跑一遍 `getReviewKeys` 的投影形状：简介列确实取得到、而且**按源查询里那个宽度截断**。
     * 宽度是从 Daos.kt 现读的，不是这里抄的第二份数——写死一个数就会在有人改窗口时两头一起骗人。
     *
     * 顺带把两种截断口径摆在一起看：SQL 的 `SUBSTR(description, 1, N)` 与推理侧
     * `rawDesc.take(N)`（UTF-16 码元）允许不逐字相等，但差到个位数以上就得停下来查归一化顺序
     * （计划 Step 8 的边界核对就在这句上）。
     */
    @Test
    fun `计数窗口的简介投影取得到也截得对`() {
        val width = synopsisWidths(queryOf("getReviewKeys")).first().toInt()
        val projection = "SELECT v.id AS video_id, v.title, v.year, SUBSTR(v.description, 1, $width) AS synopsis, " +
            "v.description AS raw FROM tb_video v WHERE v.deleted = 0 AND v.status = 1 ORDER BY v.create_time ASC"
        val rows = withLibrary { c ->
            c.prepareStatement(projection).use { ps ->
                ps.executeQuery().let { r ->
                    buildList {
                        while (r.next()) add(
                            KeyRow(
                                title = r.getString(2) ?: "",
                                year = r.getString(3),
                                synopsis = r.getString(4),
                                raw = r.getString(5) ?: ""
                            )
                        )
                    }
                }
            }
        }
        val total = withLibrary { c ->
            c.prepareStatement("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1")
                .use { ps -> ps.executeQuery().let { r -> r.next(); r.getInt(1) } }
        }
        assertEquals("投影的条数与同一段谓词的条数必须一致（多取一列不许少一行）", total, rows.size)

        val overlong = rows.count { it.raw.length > width }
        assertTrue("预置片库里一条超长简介都没有，这句截断守卫空转", overlong > 0)
        assertEquals("超长简介在投影里必须正好被截成 $width 字", overlong, rows.count { it.synopsis?.length == width })
        assertTrue("投影里不许出现超过 $width 字的简介", rows.none { (it.synopsis?.length ?: 0) > width })

        val taken = rows.count { (it.synopsis ?: "") != it.raw.take(width) }
        assertTrue(
            "SQL 截断与推理侧 take($width) 的差异到了 $taken 条，超过个位数——先查归一化顺序再谈接线",
            taken <= 9
        )
    }

    /**
     * 投影必须覆盖**最宽的消费者**：新模型按 `Mod1Text.MAX_CHARS`（384 字）的窗口打分，
     * 旧通道在自己的 `synopsisFeatures` 里再截 200 字。投影比最宽的那个窄，新模型回路就会
     * 算出第二个分——同一个条目两边算出的有效字数不同，就能路由到不同通道
     * （角标那句「简介不足」随即变成谎话）。
     */
    @Test
    fun `简介窗口宽度与推理侧的简介上限同源`() {
        val width = synopsisWidths(queryOf("getReviewKeys")).first().toInt()
        assertEquals(
            "Daos 的 SUBSTR 宽度与 Mod1Text.MAX_CHARS 不一致（两处必须一起改，改一处就分通道）",
            Mod1Text.MAX_CHARS, width
        )
    }

    // ===================== Repository：两处打分点都带简介，DTO 带上证据来源 =====================

    @Test
    fun `复查的两处打分点都必须把简介喂进模型`() {
        val source = repoSource("LocalRepository.kt")
        assertTrue(
            "countReviewPending 又只喂题名了：设置页那行「待查几部」和点进去的那一页会算出两个数",
            source.contains("model.score(FilterInput(key.title, key.synopsis.orEmpty()))")
        )
        assertFalse(
            "countReviewPending 里还留着只喂题名的打分点",
            source.contains("model.score(FilterInput(key.title))")
        )
        assertTrue(
            "toReviewDto 必须带简介打分：角标那句「简介里的『X』」全靠这一处的通道判定",
            source.contains("model.suspectOf(FilterInput(title, synopsis.orEmpty()))")
        )
        assertFalse(
            "toReviewDto 里还留着只喂题名的打分点",
            source.contains("suspectOf(FilterInput(title))")
        )
        assertTrue(
            "ReviewItemDto 必须带上证据来源，否则页面只能一律写「题名里的」",
            source.contains("notRedReasonSource = reasonSource(s, model)")
        )
    }

    // ===================== 证据来源的四级判据（页面那句角标的唯一出处） =====================

    private val dualModel = FilterModel(
        mapOf(FilterFeatures.TITLE_PREFIX + "总裁" to 2.5, FilterFeatures.DESC_PREFIX + "谍战" to 1.8),
        FilterModel.DISABLED_THRESHOLD
    )

    private val legacyModel = FilterModel(
        mapOf(FilterFeatures.TITLE_PREFIX + "总裁" to 2.5), FilterModel.DISABLED_THRESHOLD
    )

    @Test
    fun `命中简介通道的证据来源就是 synopsis`() {
        val s = dualModel.suspectOf(FilterInput("总裁的替身新娘", LONG_SPY_SYNOPSIS))
        assertEquals("走 d 通道时模型必须把通道报成 SYNOPSIS", FilterChannel.SYNOPSIS, s.channel)
        assertEquals("synopsis", reasonSource(s, dualModel))
    }

    @Test
    fun `装了双通道模型但这一条退回题名时要写成 title_fallback`() {
        val s = dualModel.suspectOf(FilterInput("总裁的替身新娘", "简介不够长"))
        assertEquals("简介不足 30 字要退回题名通道", FilterChannel.TITLE, s.channel)
        assertEquals("title_fallback", reasonSource(s, dualModel))
    }

    @Test
    fun `旧模型压根没有简介通道时写成 title`() {
        val s = legacyModel.suspectOf(FilterInput("总裁的替身新娘", LONG_SPY_SYNOPSIS))
        assertEquals("旧模型只能走题名通道", FilterChannel.TITLE, s.channel)
        assertEquals("title", reasonSource(s, legacyModel))
    }

    /**
     * 四级而不是两级：`title_fallback` 与 `title` 在**打分上完全一样**（都走题名通道），
     * 在**人的处置上正好相反**——前者是这一条的简介不够长（去补简介），后者是装的模型没有简介通道
     * （该重训/换包）。压成一级，角标就把两种相反的动作说成同一句话。
     * 第四级是「没算」（空模型 / 读坏，[FilterModel.UNSCORED]）：那时页面不挂角标，来源必须留空。
     */
    @Test
    fun `兜底与旧模型分得开而没算时留空`() {
        val fallback = dualModel.suspectOf(FilterInput("总裁的替身新娘", "短"))
        val legacy = legacyModel.suspectOf(FilterInput("总裁的替身新娘", ""))
        assertNotEquals("兜底与旧模型合成一级的话，角标就没法告诉人是哪一种", reasonSource(fallback, dualModel), reasonSource(legacy, legacyModel))
        assertEquals("", reasonSource(FilterSuspect(FilterModel.UNSCORED, "", FilterChannel.TITLE), dualModel))
        assertEquals("", reasonSource(FilterSuspect(FilterModel.UNSCORED, "", FilterChannel.TITLE), legacyModel))
    }
}

/** 投影出来的一行（形状与 ReviewKeyRow 一致，另带整段原文用于比两种截断口径） */
private data class KeyRow(
    val title: String,
    val year: String?,
    val synopsis: String?,
    val raw: String
)

/** 有效字数 ≥ [FilterFeatures.DESC_MIN_CHARS] 的简介：够长才会走 d 通道，短一句就退回题名 */
private const val LONG_SPY_SYNOPSIS = "谍战剧讲述潜伏在敌后的故事主人公经过重重考验最终完成任务全剧共三十集"
